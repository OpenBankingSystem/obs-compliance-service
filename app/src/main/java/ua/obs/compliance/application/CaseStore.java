package ua.obs.compliance.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import ua.obs.compliance.domain.ReviewCase;
import ua.obs.compliance.domain.ScreeningStatus;
import ua.obs.compliance.domain.Subject;

/** Screenings and officer cases. Must be called inside a transaction. */
public interface CaseStore {
    /** Serializes checks of the same subject until the transaction ends. */
    void lockSubject(Subject subject);
    Optional<ReviewCase> find(Subject subject, String fingerprint);
    Optional<ReviewCase> find(UUID id);
    Optional<ReviewCase> lock(UUID id);
    /** Newest first, strictly older than the given ID. */
    List<ReviewCase> list(ReviewCase.State state, UUID clientId, UUID before, int limit);
    ReviewCase insert(ReviewCase opened);
    void update(ReviewCase changed);
    /** Delivery provenance is recorded even if a reissued list has identical subjects. */
    record Delivery(long sourceVersion, long obtainedAtSeconds, String contentHash, String signingKey, String lastError) {}
    UUID record(Subject subject, String fingerprint, Map<String, Long> listVersions, Map<String, Delivery> deliveries,
                ScreeningStatus status, UUID caseId, Instant now);
    String fingerprint(Subject subject);
}
