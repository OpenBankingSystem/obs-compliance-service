package ua.obs.compliance.application;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ua.obs.compliance.domain.*;

/** Checks every party of an operation and remembers the answer together with the list versions it was based on. */
@Service
public class Screening {
    public record Answer(ScreeningStatus status, UUID screeningId) { }
    private static final int MAX_MATCHES = 200;
    private final ListStore lists;
    private final CaseStore cases;
    private final ComplianceAudit audit;
    private final ComplianceProperties settings;
    private final Clock clock;

    public Screening(ListStore lists, CaseStore cases, ComplianceAudit audit, ComplianceProperties settings, Clock clock) {
        this.lists = lists; this.cases = cases; this.audit = audit; this.settings = settings; this.clock = clock;
    }

    @Transactional
    public Answer screen(String workload, Subject subject) {
        cases.lockSubject(subject);
        var loaded = lists.lockForScreening();
        var now = clock.instant();
        requireFresh(loaded, now);
        var fingerprint = cases.fingerprint(subject);
        var matches = matches(subject);
        var known = cases.find(subject, fingerprint).orElse(null);
        ScreeningStatus status;
        if (subject.parties().stream().anyMatch(party -> party.country() != null && settings.matching().prohibitedCountries().contains(party.country())) || known != null && known.state() == ReviewCase.State.CONFIRMED)
            status = ScreeningStatus.BLOCKED;
        else if (matches.isEmpty() || known != null && known.state() == ReviewCase.State.CLEARED && known.covers(matches)) status = ScreeningStatus.CLEAR;
        else {
            status = ScreeningStatus.REVIEW;
            if (known == null) audit.caseOpened(workload, known = cases.insert(ReviewCase.open(subject, fingerprint, matches, now)));
            else if (!known.covers(matches)) {
                cases.update(known = known.reopen(matches));
                audit.caseOpened(workload, known);
            }
        }
        var versions = new TreeMap<String, Long>();
        var deliveries = new TreeMap<String, CaseStore.Delivery>();
        for (var list : loaded) if (list.version() > 0) {
            versions.put(list.code().name(), list.version());
            if (list.sourceVersion() > 0 && list.obtainedAt() != null)
                deliveries.put(list.code().name(), new CaseStore.Delivery(list.sourceVersion(), list.obtainedAt().getEpochSecond(),
                        list.contentHash(), list.signingKey(), list.lastError()));
        }
        // A slow match or a lock wait can cross the validity boundary. Roll back the whole decision in that case.
        var decidedAt = clock.instant();
        requireFresh(loaded, decidedAt);
        return new Answer(status, cases.record(subject, fingerprint, versions, deliveries, status, known == null ? null : known.id(), decidedAt));
    }

    private void requireFresh(List<ListInfo> loaded, java.time.Instant now) {
        for (var required : settings.lists().required())
            if (loaded.stream().noneMatch(list -> list.code() == required && settings.lists().fresh(list, now)))
                throw ComplianceProblem.rejected("LISTS_NOT_READY");
    }

    private List<Match> matches(Subject subject) {
        var found = new ArrayList<Match>();
        for (var party : subject.parties()) {
            for (var key : NameKey.variants(party.name())) for (var candidate : lists.similar(key.text())) {
                double best = 0;
                for (var name : candidate.nameKeys()) best = Math.max(best, NameSimilarity.score(key, NameKey.parse(name), candidate.subject().kind()));
                if (best >= settings.matching().reviewScore()) add(found, match(party, candidate, Match.By.NAME, (int) Math.round(best * 100)));
            }
            var identifiers = new HashSet<String>();
            for (var identifier : party.identifiers()) {
                var value = Identifiers.normalize(identifier);
                if (value != null) identifiers.add(value);
            }
            if (!identifiers.isEmpty()) for (var candidate : lists.identified(identifiers)) add(found, match(party, candidate, Match.By.IDENTIFIER, 100));
        }
        found.sort(Comparator.comparingInt(Match::score).reversed().thenComparing(Match::list).thenComparing(Match::sourceId));
        return found.size() <= MAX_MATCHES ? found : found.subList(0, MAX_MATCHES);
    }
    /** The same number is stronger evidence than a similar name. */
    private static void add(List<Match> found, Match match) {
        found.removeIf(known -> match.samePair(known) && known.matchedBy() == Match.By.NAME && (match.matchedBy() == Match.By.IDENTIFIER || match.score() > known.score()));
        if (found.stream().noneMatch(match::samePair)) found.add(match);
    }
    private static Match match(Party party, ListStore.Candidate candidate, Match.By by, int score) {
        var listed = candidate.subject();
        return new Match(party.role(), party.name(), candidate.list(), listed.sourceId(), listed.names().getFirst(), listed.kind(), listed.program(), listed.birthDates(), by, score);
    }
}
