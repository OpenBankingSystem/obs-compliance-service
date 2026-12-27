package ua.obs.compliance.domain;

import java.time.Duration;
import java.time.Instant;

/** Loaded state of one list. */
public record ListInfo(ListCode code, long version, int subjects, String contentHash, Instant obtainedAt, String lastError) {
    public boolean fresh(Instant now, Duration maxAge) { return version > 0 && obtainedAt != null && !obtainedAt.plus(maxAge).isBefore(now); }
}
