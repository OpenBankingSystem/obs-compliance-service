package ua.obs.compliance.domain;

import java.util.List;

/** Someone who takes part in the operation. */
public record Party(String role, String name, String country, List<String> identifiers) {
    public Party {
        if (role == null || !role.matches("[a-z][a-z0-9_]{0,63}")) throw ComplianceProblem.invalid("INVALID_PARTY_ROLE");
        if (name == null || name.isBlank() || name.length() > 500) throw ComplianceProblem.invalid("INVALID_PARTY_NAME");
        if (country != null && !country.matches("[A-Z]{2}")) throw ComplianceProblem.invalid("INVALID_PARTY_COUNTRY");
        identifiers = List.copyOf(identifiers);
        if (identifiers.size() > 10 || identifiers.stream().anyMatch(value -> value.length() > 128)) throw ComplianceProblem.invalid("INVALID_PARTY_IDENTIFIERS");
    }
}
