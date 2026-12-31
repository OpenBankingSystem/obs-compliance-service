package ua.obs.compliance.domain;

import java.time.Duration;
import java.time.Instant;

/** The local content revision and the signed delivery sequence are independent. */
public record ListInfo(ListCode code, long version, int subjects, String contentHash, Instant obtainedAt, String lastError,
                       long sourceVersion, String signingKey) {
    public static ListInfo empty(ListCode code) { return new ListInfo(code, 0, 0, null, null, null, 0, null); }
    public ListInfo refused(String error) {
        return new ListInfo(code, version, subjects, contentHash, obtainedAt, error, sourceVersion, signingKey);
    }
    public boolean fresh(Instant now, Duration maxAge, String trustedKey) {
        return version > 0 && sourceVersion > 0 && subjects > 0 && lastError == null
                && trustedKey != null && !trustedKey.isBlank() && trustedKey.equals(signingKey)
                && contentHash != null && contentHash.matches("[a-f0-9]{64}")
                && obtainedAt != null && !obtainedAt.isAfter(now) && Duration.between(obtainedAt, now).compareTo(maxAge) < 0;
    }
}
