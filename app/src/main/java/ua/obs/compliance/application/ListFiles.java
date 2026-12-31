package ua.obs.compliance.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import ua.obs.compliance.domain.ListCode;
import ua.obs.compliance.domain.ListedSubject;

/** Newest delivered copy of a list. */
public interface ListFiles {
    interface Delivery {
        /** SHA-256 over ordered file names, digests and subject counts. */
        String hash();
        long sourceVersion();
        Instant obtainedAt();
        /** Throws REJECTED for a damaged or incomplete file. */
        List<ListedSubject> read();
    }
    Optional<Delivery> latest(ListCode code);
}
