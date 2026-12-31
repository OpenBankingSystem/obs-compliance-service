package ua.obs.compliance.infrastructure.lists;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ua.obs.compliance.application.ComplianceProperties;
import ua.obs.compliance.domain.ComplianceProblem;
import ua.obs.compliance.domain.ListCode;
import ua.obs.compliance.domain.ListInfo;

class DirectoryListFilesTest {
    @TempDir Path directory;
    private KeyPair signer;
    private String publicKey;
    private String manifest;

    @BeforeEach void publish() throws Exception {
        signer = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        publicKey = Base64.getEncoder().encodeToString(signer.getPublic().getEncoded());
        var file = Files.writeString(directory.resolve("bank.csv"), "id;kind;names;identifiers;reason\nB1;PERSON;Example Person;;Synthetic\n");
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        manifest = "OBS-SANCTIONS-V1\nBANK\n1\n1800000000\nbank.csv " + digest + " 1\n";
        sign(manifest);
    }

    @Test void requiresPinnedKeyAndRechecksBytesWhenParsed() throws Exception {
        assertThatThrownBy(() -> reader("wrong-key")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reader("").latest(ListCode.BANK)).hasMessage("LIST_KEY_MISSING");
        var other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPublic().getEncoded();
        assertThatThrownBy(() -> reader(Base64.getEncoder().encodeToString(other)).latest(ListCode.BANK)).hasMessage("INVALID_LIST_SIGNATURE");
        var delivery = reader(publicKey).latest(ListCode.BANK).orElseThrow();
        assertThat(delivery.read()).hasSize(1);
        var file = directory.resolve("bank.csv");
        Files.writeString(file, Files.readString(file).replace("Example", "Changed"));
        assertThatThrownBy(delivery::read).isInstanceOf(ComplianceProblem.class).hasMessage("LIST_HASH_MISMATCH");
    }

    @Test void rejectsBadMetadataEvenWhenSigned() throws Exception {
        for (var bad : new String[] {manifest.strip(), manifest.replace("BANK", "UN"), manifest.replace("bank.csv", "file.csv"),
                manifest.replace(" 1\n", " 0\n"), manifest.replace("\n1\n", "\n-1\n"), manifest + "extra\n"}) {
            sign(bad);
            assertThatThrownBy(() -> reader(publicKey).latest(ListCode.BANK)).hasMessage("INVALID_MANIFEST");
        }
    }

    @Test void noIndirectFilesAndNoMissingProof() throws Exception {
        var inputs = reader(publicKey);
        Files.delete(directory.resolve("bank.manifest.sig"));
        assertThatThrownBy(() -> inputs.latest(ListCode.BANK)).hasMessage("INCOMPLETE_FILES");
        sign(manifest);
        var csv = directory.resolve("bank.csv");
        var moved = Files.move(csv, directory.resolve("another.csv"));
        Files.createSymbolicLink(csv, moved);
        assertThatThrownBy(() -> inputs.latest(ListCode.BANK)).hasMessage("INCOMPLETE_FILES");
    }

    @Test void acquisitionCutoffIsExclusiveAndMissingTrustFailsClosed() {
        var acquired = Instant.now();
        var lifetime = Duration.ofDays(7);
        var info = new ListInfo(ListCode.BANK, 1, 1, "a".repeat(64), acquired, null, 1, publicKey);
        assertThat(info.fresh(acquired, lifetime, publicKey)).isTrue();
        assertThat(info.fresh(acquired.minusNanos(1), lifetime, publicKey)).isFalse();
        assertThat(info.fresh(acquired.plus(lifetime), lifetime, publicKey)).isFalse();
        assertThat(info.fresh(acquired, lifetime, "")).isFalse();
        assertThat(info.refused("INCOMPLETE_FILES").fresh(acquired, lifetime, publicKey)).isFalse();
    }

    private DirectoryListFiles reader(String key) {
        var settings = new ComplianceProperties.Lists(directory.toString(), key, Set.of(ListCode.BANK), Duration.ofDays(7));
        return new DirectoryListFiles(new ComplianceProperties(settings, null));
    }
    private void sign(String value) throws Exception {
        var bytes = value.getBytes(StandardCharsets.US_ASCII);
        var signature = Signature.getInstance("Ed25519");
        signature.initSign(signer.getPrivate());
        signature.update(bytes);
        Files.write(directory.resolve("bank.manifest"), bytes);
        Files.write(directory.resolve("bank.manifest.sig"), signature.sign());
    }
}
