package ua.obs.compliance.infrastructure.persistence;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ua.obs.compliance.application.ListStore;
import ua.obs.compliance.domain.*;

/** Plain JDBC: whole lists are written in batches and names are searched with pg_trgm. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcListStore implements ListStore {
    private static final int BATCH = 1000;
    private static final int MAX_CANDIDATES = 300;
    private static final String CANDIDATE = """
            SELECT s.list_code, s.source_id, s.kind, s.name, s.program, s.birth_dates,
                   (SELECT array_agg(k.name_key) FROM compliance.listed_names k WHERE k.listed_id = s.listed_id) AS name_keys
            FROM compliance.listed_subjects s WHERE s.listed_id IN\s""";
    private final JdbcTemplate sql;
    JdbcListStore(JdbcTemplate sql) { this.sql = sql; }

    @Override public List<ListInfo> lists() { return sql.query("SELECT * FROM compliance.lists", JdbcListStore::info); }
    @Override public List<ListInfo> lockForScreening() {
        return sql.query("SELECT * FROM compliance.lists ORDER BY list_code FOR SHARE", JdbcListStore::info);
    }
    @Override public ListInfo lock(ListCode code) {
        sql.update("INSERT INTO compliance.lists (list_code, version, subjects) VALUES (?, 0, 0) ON CONFLICT DO NOTHING", code.name());
        return sql.queryForObject("SELECT * FROM compliance.lists WHERE list_code = ? FOR UPDATE", JdbcListStore::info, code.name());
    }
    @Override public void update(ListInfo next) {
        sql.update("""
                UPDATE compliance.lists SET version = ?, subjects = ?, content_hash = ?, obtained_at = ?, last_error = ?,
                    source_version = ?, signing_key = ? WHERE list_code = ?""", next.version(), next.subjects(), next.contentHash(),
                next.obtainedAt() == null ? null : Timestamp.from(next.obtainedAt()), next.lastError(), next.sourceVersion(), next.signingKey(), next.code().name());
    }

    @Override public void replace(ListInfo next, List<ListedSubject> subjects, Instant now) {
        sql.update("DELETE FROM compliance.listed_subjects WHERE list_code = ?", next.code().name());
        for (int from = 0; from < subjects.size(); from += BATCH) insert(next.code(), subjects.subList(from, Math.min(subjects.size(), from + BATCH)));
        // Without fresh statistics PostgreSQL scans every name instead of using the trigram index.
        sql.execute("ANALYZE compliance.listed_subjects, compliance.listed_names, compliance.listed_identifiers");
        update(next);
        sql.update("UPDATE compliance.lists SET loaded_at = ? WHERE list_code = ?", Timestamp.from(now), next.code().name());
    }
    private void insert(ListCode code, List<ListedSubject> subjects) {
        sql.batchUpdate("INSERT INTO compliance.listed_subjects (list_code, source_id, kind, name, program, birth_dates) VALUES (?, ?, ?, ?, ?, ?)", subjects, BATCH, (row, subject) -> {
            row.setString(1, code.name()); row.setString(2, subject.sourceId()); row.setString(3, subject.kind().name()); row.setString(4, subject.names().getFirst());
            row.setString(5, subject.program()); row.setArray(6, row.getConnection().createArrayOf("text", subject.birthDates().toArray()));
        });
        var names = new ArrayList<String[]>();
        var identifiers = new ArrayList<String[]>();
        for (var subject : subjects) {
            var keys = new LinkedHashSet<String>();
            for (var name : subject.names()) for (var key : NameKey.variants(name)) keys.add(key.text());
            for (var key : keys) names.add(new String[] {code.name(), subject.sourceId(), key});
            for (var identifier : subject.identifiers()) identifiers.add(new String[] {code.name(), subject.sourceId(), identifier});
        }
        link("listed_names (listed_id, name_key)", names);
        link("listed_identifiers (listed_id, identifier)", identifiers);
    }
    private void link(String target, List<String[]> rows) {
        sql.batchUpdate("INSERT INTO compliance." + target + " SELECT listed_id, ? FROM compliance.listed_subjects WHERE list_code = ? AND source_id = ?", rows, BATCH, (row, values) -> {
            row.setString(1, values[2]); row.setString(2, values[0]); row.setString(3, values[1]);
        });
    }

    @Override public List<Candidate> similar(String nameKey) {
        // A low bar on purpose: it only limits what is scored exactly afterwards.
        sql.queryForObject("SELECT set_config('pg_trgm.similarity_threshold', '0.35', true)", String.class);
        return sql.query(CANDIDATE + """
                (SELECT listed_id FROM (SELECT listed_id, max(compliance.similarity(name_key, ?)) AS near FROM compliance.listed_names
                    WHERE name_key OPERATOR(compliance.%) ? GROUP BY listed_id ORDER BY near DESC, listed_id LIMIT ?) best)""", JdbcListStore::candidate, nameKey, nameKey, MAX_CANDIDATES);
    }
    @Override public List<Candidate> identified(Set<String> identifiers) {
        return sql.query(connection -> {
            var statement = connection.prepareStatement(CANDIDATE + "(SELECT listed_id FROM compliance.listed_identifiers WHERE identifier = ANY (?))");
            statement.setArray(1, connection.createArrayOf("text", identifiers.toArray()));
            return statement;
        }, JdbcListStore::candidate);
    }

    private static ListInfo info(ResultSet row, int number) throws SQLException {
        var obtained = row.getTimestamp("obtained_at");
        return new ListInfo(ListCode.valueOf(row.getString("list_code")), row.getLong("version"), row.getInt("subjects"), row.getString("content_hash"),
                obtained == null ? null : obtained.toInstant(), row.getString("last_error"), row.getLong("source_version"), row.getString("signing_key"));
    }
    private static Candidate candidate(ResultSet row, int number) throws SQLException {
        return new Candidate(ListCode.valueOf(row.getString("list_code")), new ListedSubject(row.getString("source_id"), SubjectKind.valueOf(row.getString("kind")),
                List.of(row.getString("name")), Set.of(), texts(row.getArray("birth_dates")), row.getString("program")), texts(row.getArray("name_keys")));
    }
    private static List<String> texts(Array array) throws SQLException { return array == null ? List.of() : List.of((String[]) array.getArray()); }
}
