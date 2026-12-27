package ua.obs.compliance.application;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ua.obs.compliance.domain.ComplianceProblem;
import ua.obs.compliance.domain.ListCode;
import ua.obs.compliance.domain.ListInfo;
import ua.obs.compliance.domain.ReviewCase;

/** Work of the compliance officer. */
@Service
public class CaseReview {
    public record Page(List<ReviewCase> cases, UUID next) { }
    public record ListState(ListInfo list, boolean required, boolean fresh) { }
    private final CaseStore cases;
    private final ListStore lists;
    private final ComplianceAudit audit;
    private final ComplianceProperties settings;
    private final Clock clock;

    public CaseReview(CaseStore cases, ListStore lists, ComplianceAudit audit, ComplianceProperties settings, Clock clock) {
        this.cases = cases; this.lists = lists; this.audit = audit; this.settings = settings; this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Page list(ReviewCase.State state, UUID clientId, UUID before, int size) {
        if (size < 1 || size > 200) throw ComplianceProblem.invalid("INVALID_PAGE_SIZE");
        var found = cases.list(state, clientId, before, size + 1);
        return found.size() <= size ? new Page(found, null) : new Page(found.subList(0, size), found.get(size - 1).id());
    }
    @Transactional(readOnly = true)
    public ReviewCase get(UUID id) { return cases.find(id).orElseThrow(CaseReview::notFound); }

    @Transactional
    public ReviewCase decide(UUID employee, UUID id, long expectedRevision, ReviewCase.State decision, String reason) {
        var decided = cases.lock(id).orElseThrow(CaseReview::notFound).decide(expectedRevision, decision, employee, reason, clock.instant());
        cases.update(decided);
        audit.caseDecided(employee, decided);
        return decided;
    }

    @Transactional(readOnly = true)
    public List<ListState> lists() {
        var loaded = lists.lists();
        return java.util.Arrays.stream(ListCode.values()).map(code -> {
            var list = loaded.stream().filter(value -> value.code() == code).findFirst().orElse(new ListInfo(code, 0, 0, null, null, null));
            return new ListState(list, settings.lists().required().contains(code), list.fresh(clock.instant(), settings.lists().maxAge()));
        }).toList();
    }
    private static ComplianceProblem notFound() { return new ComplianceProblem(ComplianceProblem.Kind.NOT_FOUND, "CASE_NOT_FOUND"); }
}
