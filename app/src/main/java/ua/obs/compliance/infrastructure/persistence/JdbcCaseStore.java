package ua.obs.compliance.infrastructure.persistence;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import ua.obs.compliance.application.CaseStore;
import ua.obs.compliance.domain.*;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcCaseStore implements CaseStore {
    private final JdbcTemplate sql;
    private final JsonMapper json;
    JdbcCaseStore(JdbcTemplate sql, JsonMapper json) { this.sql = sql; this.json = json; }

    @Override public void lockSubject(Subject subject) {
        sql.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?, 0))", Integer.class, "compliance:" + subject.type() + ":" + subject.id());
    }
    @Override public Optional<ReviewCase> find(Subject subject, String fingerprint) {
        return one("subject_type = ? AND subject_id = ? AND fingerprint = ?", subject.type(), subject.id(), fingerprint);
    }
    @Override public Optional<ReviewCase> find(UUID id) { return one("case_id = ?", id); }
    @Override public Optional<ReviewCase> lock(UUID id) { return one("case_id = ? FOR UPDATE", id); }
    private Optional<ReviewCase> one(String where, Object... parameters) { return sql.query("SELECT * FROM compliance.cases WHERE " + where, this::row, parameters).stream().findFirst(); }

    @Override public List<ReviewCase> list(ReviewCase.State state, UUID clientId, UUID before, int limit) {
        return sql.query("""
                SELECT * FROM compliance.cases WHERE (?::text IS NULL OR state = ?) AND (?::uuid IS NULL OR client_id = ?) AND (?::uuid IS NULL OR case_id < ?)
                ORDER BY case_id DESC LIMIT ?""", this::row, state == null ? null : state.name(), state == null ? null : state.name(), clientId, clientId, before, before, limit);
    }
    @Override public ReviewCase insert(ReviewCase opened) {
        var subject = opened.subject();
        return sql.queryForObject("""
                INSERT INTO compliance.cases (client_id, subject_type, subject_id, fingerprint, parties, matches, state, revision, opened_at)
                VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?) RETURNING *""", this::row, subject.clientId(), subject.type(), subject.id(), opened.fingerprint(),
                json.writeValueAsString(subject.parties()), json.writeValueAsString(opened.matches()), opened.state().name(), opened.revision(), Timestamp.from(opened.openedAt()));
    }
    @Override public void update(ReviewCase changed) {
        sql.update("UPDATE compliance.cases SET matches = ?::jsonb, state = ?, revision = ?, decided_by = ?, reason = ?, decided_at = ? WHERE case_id = ?",
                json.writeValueAsString(changed.matches()), changed.state().name(), changed.revision(), changed.decidedBy(), changed.reason(),
                changed.decidedAt() == null ? null : Timestamp.from(changed.decidedAt()), changed.id());
    }
    @Override public UUID record(Subject subject, String fingerprint, Map<String, Long> listVersions, Map<String, Delivery> deliveries,
                                 ScreeningStatus status, UUID caseId, Instant now) {
        return sql.queryForObject("""
                INSERT INTO compliance.screenings (client_id, subject_type, subject_id, fingerprint, parties, list_versions, list_deliveries, status, case_id, screened_at)
                VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?) RETURNING screening_id""", UUID.class, subject.clientId(), subject.type(), subject.id(), fingerprint,
                json.writeValueAsString(subject.parties()), json.writeValueAsString(listVersions), json.writeValueAsString(deliveries),
                status.name(), caseId, Timestamp.from(now));
    }
    @Override public String fingerprint(Subject subject) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(List.of(subject.clientId(), subject.parties())))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private ReviewCase row(ResultSet row, int number) throws SQLException {
        var decided = row.getTimestamp("decided_at");
        return new ReviewCase(row.getObject("case_id", UUID.class), new Subject(row.getObject("client_id", UUID.class), row.getString("subject_type"), row.getString("subject_id"),
                List.of(json.readValue(row.getString("parties"), Party[].class))), row.getString("fingerprint"), List.of(json.readValue(row.getString("matches"), Match[].class)),
                ReviewCase.State.valueOf(row.getString("state")), row.getLong("revision"), row.getTimestamp("opened_at").toInstant(), row.getObject("decided_by", UUID.class),
                row.getString("reason"), decided == null ? null : decided.toInstant());
    }
}
