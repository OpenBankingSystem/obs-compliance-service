package ua.obs.compliance.domain;

import java.util.List;

/** Why an officer has to look: which party resembles which list entry. Score is 0..100. */
public record Match(String partyRole, String partyName, ListCode list, String sourceId, String listedName, SubjectKind kind, String program,
        List<String> birthDates, By matchedBy, int score) {
    public enum By { NAME, IDENTIFIER }
    public Match { birthDates = List.copyOf(birthDates); }

    /** Groups multiple aliases and identifiers for the same party and source record. */
    public boolean samePair(Match other) { return partyRole.equals(other.partyRole) && list == other.list && sourceId.equals(other.sourceId); }
}
