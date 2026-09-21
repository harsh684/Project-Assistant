package com.projectanalyser.analysis;

import com.projectanalyser.analysis.HealthScore.SubScore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Persistence for analysis runs and their findings.
 *
 * Findings are inserted in one batch with {@code ON CONFLICT DO NOTHING}
 * against the unique fingerprint index from V5__analysis.sql. That makes
 * deduplication the database's job rather than a set the service has to
 * remember to build - and it holds even when two tools report the same issue
 * from different passes.
 */
@Repository
public class AnalysisStore {

    private static final Logger log = LoggerFactory.getLogger(AnalysisStore.class);

    private static final TypeReference<List<SubScore>> SUB_SCORES = new TypeReference<>() {};

    private static final String COLUMNS = """
            id, repository_id, user_id, status, health_score, sub_scores, files_scanned,
            duration_ms, llm_pass_ran, tools_run, error_message, created_at, finished_at
            """;

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper json;

    public AnalysisStore(JdbcClient jdbc, JdbcTemplate jdbcTemplate, ObjectMapper json) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
        this.json = json;
    }

    @Transactional
    public AnalysisRun start(long repositoryId, Long userId) {
        return jdbc.sql("""
                        INSERT INTO analysis_runs (repository_id, user_id, status)
                        VALUES (:repoId, :userId, 'RUNNING')
                        RETURNING
                        """ + COLUMNS)
                .param("repoId", repositoryId)
                .param("userId", userId)
                .query(this::mapRun)
                .single();
    }

    @Transactional
    public void complete(long runId, HealthScore.Result score, int filesScanned,
                         int durationMs, boolean llmPassRan, List<String> toolsRun) {
        jdbc.sql("""
                        UPDATE analysis_runs
                           SET status = 'COMPLETE',
                               health_score = :score,
                               sub_scores = CAST(:subScores AS jsonb),
                               files_scanned = :files,
                               duration_ms = :duration,
                               llm_pass_ran = :llmRan,
                               tools_run = :tools,
                               error_message = NULL,
                               finished_at = now()
                         WHERE id = :id
                        """)
                .param("score", score.score())
                .param("subScores", json.writeValueAsString(score.subScores()))
                .param("files", filesScanned)
                .param("duration", durationMs)
                .param("llmRan", llmPassRan)
                .param("tools", String.join(",", toolsRun))
                .param("id", runId)
                .update();
    }

    @Transactional
    public void fail(long runId, String message) {
        jdbc.sql("""
                        UPDATE analysis_runs
                           SET status = 'FAILED', error_message = :message, finished_at = now()
                         WHERE id = :id
                        """)
                .param("message", message == null ? "Analysis failed." : truncate(message))
                .param("id", runId)
                .update();
    }

    /**
     * @return how many rows were actually written, which is less than the input
     *         whenever two tools agreed - worth logging, since a large gap means
     *         the tool set overlaps more than it complements
     */
    @Transactional
    public int saveFindings(long runId, long repositoryId, List<Finding> findings) {
        if (findings.isEmpty()) {
            return 0;
        }
        int[] written = jdbcTemplate.batchUpdate("""
                        INSERT INTO findings
                            (analysis_run_id, repository_id, path, line, severity, category,
                             source, title, description, suggestion, fingerprint)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (analysis_run_id, fingerprint) DO NOTHING
                        """,
                findings.stream().map(finding -> new Object[]{
                        runId, repositoryId, finding.path(), finding.line(),
                        finding.severity().name(), finding.category().name(), finding.source(),
                        truncate(finding.title()), truncate(finding.description()),
                        truncate(finding.suggestion()), finding.fingerprint()
                }).toList());

        int inserted = 0;
        for (int count : written) {
            // batchUpdate reports SUCCESS_NO_INFO (-2) on some drivers; only
            // positive counts are meaningful.
            inserted += count > 0 ? count : 0;
        }
        if (inserted < findings.size()) {
            log.debug("Deduplicated {} of {} findings for run {}",
                    findings.size() - inserted, findings.size(), runId);
        }
        return inserted;
    }

    /**
     * The run row a retrying job should reuse.
     *
     * A job that fails and is retried would otherwise leave a RUNNING row behind
     * on every attempt, and the repository's "latest" run would be an abandoned
     * one rather than the real result.
     */
    @Transactional(readOnly = true)
    public Optional<AnalysisRun> latestRunning(long repositoryId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM analysis_runs
                        WHERE repository_id = :repoId AND status = 'RUNNING'
                        ORDER BY created_at DESC
                        LIMIT 1
                        """)
                .param("repoId", repositoryId)
                .query(this::mapRun)
                .optional();
    }

    @Transactional(readOnly = true)
    public Optional<AnalysisRun> latest(long repositoryId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM analysis_runs
                        WHERE repository_id = :repoId
                        ORDER BY created_at DESC
                        LIMIT 1
                        """)
                .param("repoId", repositoryId)
                .query(this::mapRun)
                .optional();
    }

    @Transactional(readOnly = true)
    public Optional<AnalysisRun> find(long runId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM analysis_runs WHERE id = :id")
                .param("id", runId)
                .query(this::mapRun)
                .optional();
    }

    /** Worst first, so the list opens on what matters rather than on line 1 of the first file. */
    @Transactional(readOnly = true)
    public List<Finding> findings(long runId) {
        return jdbc.sql("""
                        SELECT path, line, severity, category, source, title,
                               description, suggestion, fingerprint
                          FROM findings
                         WHERE analysis_run_id = :runId
                         ORDER BY CASE severity
                                    WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1
                                    WHEN 'MEDIUM' THEN 2 WHEN 'LOW' THEN 3 ELSE 4 END,
                                  path, line
                        """)
                .param("runId", runId)
                .query((rs, rowNum) -> new Finding(
                        rs.getString("path"),
                        rs.getInt("line"),
                        Finding.Severity.parse(rs.getString("severity")),
                        Finding.Category.parse(rs.getString("category")),
                        rs.getString("source"),
                        rs.getString("title"),
                        rs.getString("description"),
                        rs.getString("suggestion"),
                        rs.getString("fingerprint")))
                .list();
    }

    private AnalysisRun mapRun(ResultSet rs, int rowNum) throws SQLException {
        return new AnalysisRun(
                rs.getLong("id"),
                rs.getLong("repository_id"),
                rs.getObject("user_id", Long.class),
                AnalysisRun.Status.valueOf(rs.getString("status")),
                (Integer) rs.getObject("health_score"),
                readSubScores(rs.getString("sub_scores")),
                (Integer) rs.getObject("files_scanned"),
                (Integer) rs.getObject("duration_ms"),
                rs.getBoolean("llm_pass_ran"),
                rs.getString("tools_run"),
                rs.getString("error_message"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class));
    }

    /**
     * A run whose sub-scores will not parse still has its composite and its
     * findings, which is most of the value. Losing the breakdown is a degraded
     * read; throwing would make the whole report unopenable.
     */
    private List<SubScore> readSubScores(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(raw, SUB_SCORES);
        } catch (RuntimeException ex) {
            log.warn("Could not deserialise sub_scores; returning empty", ex);
            return List.of();
        }
    }

    private static String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= 4000 ? text : text.substring(0, 4000) + "…";
    }
}
