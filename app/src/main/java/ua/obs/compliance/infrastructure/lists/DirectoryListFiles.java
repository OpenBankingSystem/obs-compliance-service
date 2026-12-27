package ua.obs.compliance.infrastructure.lists;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ua.obs.compliance.application.ComplianceProperties;
import ua.obs.compliance.application.ListFiles;
import ua.obs.compliance.domain.ComplianceProblem;
import ua.obs.compliance.domain.ListCode;
import ua.obs.compliance.domain.ListedSubject;
import ua.obs.compliance.domain.SubjectKind;

/** Files in one directory. Their modification time tells when the bank obtained them. */
@Component
class DirectoryListFiles implements ListFiles {
    private final Path directory;
    DirectoryListFiles(ComplianceProperties settings) {
        var configured = settings.lists().directory();
        directory = configured == null || configured.isBlank() ? null : Path.of(configured);
        if (directory != null && !Files.isDirectory(directory)) throw new IllegalArgumentException("compliance.lists.directory is not a directory");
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
        var files = names(code).stream().map(directory::resolve).toList();
        if (files.stream().noneMatch(Files::isRegularFile)) return Optional.empty();
        if (!files.stream().allMatch(Files::isRegularFile)) throw ComplianceProblem.rejected("INCOMPLETE_FILES");
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            var obtained = Instant.MAX;
            for (var file : files) {
                try (var input = new DigestInputStream(Files.newInputStream(file), digest)) { input.transferTo(java.io.OutputStream.nullOutputStream()); }
                var modified = Files.getLastModifiedTime(file).toInstant();
                if (modified.isBefore(obtained)) obtained = modified;
            }
            return Optional.of(new DeliveredFiles(code, files, HexFormat.of().formatHex(digest.digest()), obtained.truncatedTo(ChronoUnit.MICROS)));
        } catch (IOException unreadable) { throw new UncheckedIOException(unreadable); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private record DeliveredFiles(ListCode code, List<Path> files, String hash, Instant obtainedAt) implements Delivery {
        @Override public List<ListedSubject> read() {
            try {
                return switch (code) {
                    case UA_NSDC -> {
                        var all = new ArrayList<>(ListParsers.nsdc(files.getFirst(), SubjectKind.PERSON));
                        all.addAll(ListParsers.nsdc(files.getLast(), SubjectKind.ORGANISATION));
                        yield all;
                    }
                    case UN -> ListParsers.un(files.getFirst());
                    case EU -> ListParsers.eu(files.getFirst());
                    case OFAC -> ListParsers.ofac(files.getFirst());
                    case BANK -> ListParsers.bank(files.getFirst());
                };
            } catch (IOException | IllegalArgumentException damaged) { throw ComplianceProblem.rejected("DAMAGED_FILE"); }
        }
    }
}
