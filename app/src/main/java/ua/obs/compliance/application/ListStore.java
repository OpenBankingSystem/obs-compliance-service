package ua.obs.compliance.application;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import ua.obs.compliance.domain.ListCode;
import ua.obs.compliance.domain.ListInfo;
import ua.obs.compliance.domain.ListedSubject;

/** Loaded lists and the search in them. Must be called inside a transaction. */
public interface ListStore {
    record Candidate(ListCode list, ListedSubject subject, List<String> nameKeys) { }
    List<ListInfo> lists();
    /** Keep the checked revisions and the matching subjects consistent through the screening transaction. */
    List<ListInfo> lockForScreening();
    /** Locks the list for this transaction and returns its state. */
    ListInfo lock(ListCode code);
    void replace(ListInfo next, List<ListedSubject> subjects, Instant now);
    void update(ListInfo next);
    /** Entries with a roughly similar name; the caller scores them. */
    List<Candidate> similar(String nameKey);
    List<Candidate> identified(Set<String> identifiers);
}
