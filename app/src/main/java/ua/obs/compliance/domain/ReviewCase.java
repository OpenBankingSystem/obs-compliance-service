package ua.obs.compliance.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Matches of one operation waiting for, or decided by, a compliance officer. */
public record ReviewCase(UUID id, Subject subject, String fingerprint, List<Match> matches, State state, long revision, Instant openedAt,
        UUID decidedBy, String reason, Instant decidedAt) {
    public enum State { OPEN, CLEARED, CONFIRMED }
    public ReviewCase { matches = List.copyOf(matches); }

    public static ReviewCase open(Subject subject, String fingerprint, List<Match> matches, Instant now) {
        return new ReviewCase(null, subject, fingerprint, matches, State.OPEN, 1, now, null, null, null);
    }
    // The source may keep its ID while changing a name, identifier match, programme or birth date.
    public boolean covers(List<Match> found) { return matches.containsAll(found); }

    /** A list changed after the decision: the officer has not seen the new pair, so the case opens again. */
    public ReviewCase reopen(List<Match> found) {
        var all = new ArrayList<>(found);
        for (var known : matches) if (found.stream().noneMatch(known::samePair)) all.add(known);
        return new ReviewCase(id, subject, fingerprint, all, State.OPEN, revision + 1, openedAt, null, null, null);
    }
    public ReviewCase decide(long expectedRevision, State decision, UUID employee, String why, Instant now) {
        if (revision != expectedRevision) throw new ComplianceProblem(ComplianceProblem.Kind.CONFLICT, "REVISION_CONFLICT");
        if (state != State.OPEN) throw ComplianceProblem.rejected("CASE_ALREADY_DECIDED");
        if (decision != State.CLEARED && decision != State.CONFIRMED) throw ComplianceProblem.invalid("INVALID_DECISION");
        if (why == null || why.strip().length() < 10 || why.length() > 1000) throw ComplianceProblem.invalid("REASON_REQUIRED");
        return new ReviewCase(id, subject, fingerprint, matches, decision, revision + 1, openedAt, employee, why.strip(), now);
    }
}
