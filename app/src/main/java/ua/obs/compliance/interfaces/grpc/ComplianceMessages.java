package ua.obs.compliance.interfaces.grpc;

import com.google.protobuf.Timestamp;
import java.time.Instant;
import java.util.UUID;
import ua.obs.compliance.api.v1.*;
import ua.obs.compliance.application.CaseReview;
import ua.obs.compliance.domain.ComplianceProblem;
import ua.obs.compliance.domain.ReviewCase;

final class ComplianceMessages {
    private ComplianceMessages() { }

    static ua.obs.compliance.domain.Party party(Party value) {
        return new ua.obs.compliance.domain.Party(value.getRole(), value.getName(), value.hasCountry() ? value.getCountry() : null, value.getIdentifiersList());
    }
    static Case reviewCase(ReviewCase value) {
        var subject = value.subject();
        var result = Case.newBuilder().setId(value.id().toString()).setClientId(subject.clientId().toString()).setSubjectType(subject.type()).setSubjectId(subject.id())
                .setState(CaseState.valueOf("CASE_STATE_" + value.state())).setRevision(value.revision()).setOpenedAt(timestamp(value.openedAt()));
        for (var party : subject.parties()) {
            var item = Party.newBuilder().setRole(party.role()).setName(party.name()).addAllIdentifiers(party.identifiers());
            if (party.country() != null) item.setCountry(party.country());
            result.addParties(item);
        }
        for (var match : value.matches()) result.addMatches(Match.newBuilder().setPartyRole(match.partyRole()).setPartyName(match.partyName()).setList(match.list().name())
                .setSourceId(match.sourceId()).setListedName(match.listedName()).setKind(match.kind().name()).setProgram(match.program()).addAllBirthDates(match.birthDates())
                .setMatchedBy(match.matchedBy().name()).setScore(match.score()));
        if (value.decidedBy() != null) result.setDecidedBy(value.decidedBy().toString()).setReason(value.reason()).setDecidedAt(timestamp(value.decidedAt()));
        return result.build();
    }
    static SanctionsList list(CaseReview.ListState state) {
        var list = state.list();
        var result = SanctionsList.newBuilder().setCode(list.code().name()).setRequired(state.required()).setVersion(list.version()).setSubjects(list.subjects()).setFresh(state.fresh());
        if (list.obtainedAt() != null) result.setObtainedAt(timestamp(list.obtainedAt()));
        if (list.lastError() != null) result.setLastError(list.lastError());
        return result.build();
    }
    static UUID uuid(String value, String code) {
        try {
            var id = UUID.fromString(value);
            if (id.toString().equals(value) && id.variant() == 2) return id;
        } catch (IllegalArgumentException malformed) { /* reported below */ }
        throw ComplianceProblem.invalid(code);
    }
    private static Timestamp timestamp(Instant value) { return Timestamp.newBuilder().setSeconds(value.getEpochSecond()).setNanos(value.getNano()).build(); }
}
