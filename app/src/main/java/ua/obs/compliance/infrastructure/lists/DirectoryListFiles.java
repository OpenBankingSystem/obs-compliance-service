package ua.obs.compliance.infrastructure.lists;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ua.obs.compliance.application.ComplianceProperties;
import ua.obs.compliance.application.ListFiles;
import ua.obs.compliance.domain.ComplianceProblem;
import ua.obs.compliance.domain.ListCode;
import ua.obs.compliance.domain.ListedSubject;
import ua.obs.compliance.domain.SubjectKind;

/** A detached signature authenticates an exact set of files, the source sequence and the bank's acquisition time. */
@Component
class DirectoryListFiles implements ListFiles {
    private final Path directory;
    private final PublicKey signer;

    DirectoryListFiles(ComplianceProperties settings) {
        var configured = settings.lists().directory();
        directory = configured == null || configured.isBlank() ? null : Path.of(configured);
        if (directory != null && !Files.isDirectory(directory)) throw new IllegalArgumentException("compliance.lists.directory is not a directory");
        var encoded = settings.lists().publicKey();
        if (encoded == null || encoded.isBlank()) { signer = null; return; }
        try {
            signer = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(encoded)));
            if (!Base64.getEncoder().encodeToString(signer.getEncoded()).equals(encoded)) throw new IllegalArgumentException();
        } catch (GeneralSecurityException | IllegalArgumentException invalid) {
            throw new IllegalArgumentException("compliance.lists.public-key must be a Base64 Ed25519 SubjectPublicKeyInfo");
        }
    }

    private static List<String> names(ListCode code) {
        return switch (code) {
            case UA_NSDC -> List.of("ua_nsdc_individual.json", "ua_nsdc_legal.json");
            case UN -> List.of("un.xml");
            case EU -> List.of("eu.xml");
            case OFAC -> List.of("ofac.xml");
            case BANK -> List.of("bank.csv");
        };
    }

    @Override public Optional<Delivery> latest(ListCode code) {
        if (directory == null) return Optional.empty();
        var names = names(code);
        var stem = code.name().toLowerCase(Locale.ROOT) + ".manifest";
        var manifest = directory.resolve(stem);
        var signature = directory.resolve(stem + ".sig");
        if (Files.notExists(manifest, LinkOption.NOFOLLOW_LINKS) && Files.notExists(signature, LinkOption.NOFOLLOW_LINKS)
                && names.stream().allMatch(name -> Files.notExists(directory.resolve(name), LinkOption.NOFOLLOW_LINKS))) return Optional.empty();
        if (signer == null) throw ComplianceProblem.rejected("LIST_KEY_MISSING");
        if (!regular(manifest) || !regular(signature) || !names.stream().allMatch(name -> regular(directory.resolve(name))))
            throw ComplianceProblem.rejected("INCOMPLETE_FILES");
        try {
            var bytes = readBounded(manifest, 2048);
            var proof = readBounded(signature, 64);
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(signer);
            verifier.update(bytes);
            if (proof.length != 64 || !verifier.verify(proof)) throw ComplianceProblem.rejected("INVALID_LIST_SIGNATURE");
            return Optional.of(parse(code, names, bytes));
        } catch (GeneralSecurityException invalid) { throw ComplianceProblem.rejected("INVALID_LIST_SIGNATURE"); }
        catch (IOException damaged) { throw ComplianceProblem.rejected("UNREADABLE_FILES"); }
        catch (IllegalArgumentException invalid) { throw ComplianceProblem.rejected("INVALID_MANIFEST"); }
    }

    private Delivery parse(ListCode code, List<String> names, byte[] bytes) throws IOException {
        var lines = new String(bytes, StandardCharsets.US_ASCII).split("\n", -1);
        if (lines.length != 5 + names.size() || !lines[0].equals("OBS-SANCTIONS-V1") || !lines[1].equals(code.name())
                || !lines[2].matches("[1-9][0-9]{0,18}") || !lines[3].matches("[1-9][0-9]{0,11}") || !lines[lines.length - 1].isEmpty())
            throw ComplianceProblem.rejected("INVALID_MANIFEST");
        var version = Long.parseLong(lines[2]);
        var obtainedAt = Instant.ofEpochSecond(Long.parseLong(lines[3]));
        var parts = new ArrayList<Part>();
        var digest = sha256();
        for (int i = 0; i < names.size(); i++) {
            var line = lines[i + 4];
            var fields = line.split(" ", -1);
            if (fields.length != 3 || !names.get(i).equals(fields[0]) || !fields[1].matches("[a-f0-9]{64}") || !fields[2].matches("[1-9][0-9]{0,9}"))
                throw ComplianceProblem.rejected("INVALID_MANIFEST");
            digest.update((line + "\n").getBytes(StandardCharsets.US_ASCII));
            var part = new Part(directory.resolve(fields[0]), fields[1], Integer.parseInt(fields[2]));
            // Even a replay of the current manifest must still have all its original files.
            try (var input = part.open()) {
                input.transferTo(OutputStream.nullOutputStream());
                part.verify(input);
            }
            parts.add(part);
        }
        return new Verified(code, List.copyOf(parts), HexFormat.of().formatHex(digest.digest()), version, obtainedAt);
    }

    private static boolean regular(Path path) { return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS); }
    private static byte[] readBounded(Path path, int limit) throws IOException {
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            var bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) throw ComplianceProblem.rejected("INVALID_MANIFEST");
            return bytes;
        }
    }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private record Part(Path path, String hash, int count) {
        DigestInputStream open() throws IOException {
            return new DigestInputStream(new BufferedInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS), 1 << 16), sha256());
        }
        void verify(DigestInputStream input) {
            if (!hash.equals(HexFormat.of().formatHex(input.getMessageDigest().digest()))) throw ComplianceProblem.rejected("LIST_HASH_MISMATCH");
        }
    }

    private record Verified(ListCode code, List<Part> files, String hash, long sourceVersion, Instant obtainedAt) implements Delivery {
        @Override public List<ListedSubject> read() {
            var all = new ArrayList<ListedSubject>();
            for (var part : files) {
                try (var input = part.open()) {
                    var subjects = switch (code) {
                        case UA_NSDC -> ListParsers.nsdc(input, part == files.getFirst() ? SubjectKind.PERSON : SubjectKind.ORGANISATION);
                        case UN -> ListParsers.un(input);
                        case EU -> ListParsers.eu(input);
                        case OFAC -> ListParsers.ofac(input);
                        case BANK -> ListParsers.bank(input);
                    };
                    // The file can be replaced during import. Verify exactly the stream seen by the parser.
                    part.verify(input);
                    if (subjects.isEmpty()) throw ComplianceProblem.rejected("EMPTY_LIST");
                    if (subjects.size() != part.count()) throw ComplianceProblem.rejected("SUBJECT_COUNT_MISMATCH");
                    all.addAll(subjects);
                } catch (IOException | IllegalArgumentException damaged) { throw ComplianceProblem.rejected("DAMAGED_FILE"); }
            }
            return all;
        }
    }
}
