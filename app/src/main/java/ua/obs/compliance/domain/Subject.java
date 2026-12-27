package ua.obs.compliance.domain;

import java.util.List;
import java.util.UUID;

/** The operation being checked. The same subject with other parties is a different check. */
public record Subject(UUID clientId, String type, String id, List<Party> parties) {
    public Subject {
        if (clientId == null) throw ComplianceProblem.invalid("INVALID_CLIENT_ID");
        if (type == null || !type.matches("[A-Z][A-Z0-9_]{0,63}")) throw ComplianceProblem.invalid("INVALID_SUBJECT_TYPE");
        if (id == null || !id.matches("[A-Za-z0-9_.:-]{1,128}")) throw ComplianceProblem.invalid("INVALID_SUBJECT_ID");
        parties = List.copyOf(parties);
        if (parties.isEmpty() || parties.size() > 20) throw ComplianceProblem.invalid("INVALID_PARTY_COUNT");
    }
}
