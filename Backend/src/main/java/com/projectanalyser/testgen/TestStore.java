package com.projectanalyser.testgen;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

@Repository
public class TestStore {

    private static final Logger log = LoggerFactory.getLogger(TestStore.class);

    private static final TypeReference<List<String>> PATHS = new TypeReference<>() {};
    private static final TypeReference<List<TestRun.TestCase>> CASES = new TypeReference<>() {};

    private static final String RUN_COLUMNS = """
            id, repository_id, user_id, status, target_paths, error_message, created_at, finished_at
            """;

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public TestStore(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional
    public long start(long repositoryId, Long userId, List<String> targetPaths) {
        return jdbc.sql("""
                        INSERT INTO test_runs (repository_id, user_id, status, target_paths)
                        VALUES (:repoId, :userId, 'RUNNING', CAST(:paths AS jsonb))
                        RETURNING id
                        """)
                .param("repoId", repositoryId)
                .param("userId", userId)
                .param("paths", json.writeValueAsString(targetPaths))
                .query(Long.class)
                .single();
    }

    @Transactional
    public void complete(long runId) {
        jdbc.sql("UPDATE test_runs SET status = 'COMPLETE', finished_at = now() WHERE id = :id")
                .param("id", runId)
                .update();
    }

    @Transactional
    public void fail(long runId, String message) {
        jdbc.sql("""
                        UPDATE test_runs
                           SET status = 'FAILED', error_message = :message, finished_at = now()
                         WHERE id = :id
                        """)
                .param("message", message == null ? "Generation failed." : truncate(message))
                .param("id", runId)
                .update();
    }

    @Transactional
    public void saveSuite(long runId, long repositoryId, String targetPath, String framework,
                          String testPath, String code, List<TestRun.TestCase> cases,
                          String notes) {
        jdbc.sql("""
                        INSERT INTO generated_tests
                            (test_run_id, repository_id, target_path, framework, test_path,
                             code, cases, executed, passed, output, repair_attempts, notes)
                        VALUES (:runId, :repoId, :target, :framework, :testPath,
                                :code, CAST(:cases AS jsonb), false, false, '', 0, :notes)
                        """)
                .param("runId", runId)
                .param("repoId", repositoryId)
                .param("target", targetPath)
                .param("framework", framework)
                .param("testPath", testPath)
                .param("code", code)
                .param("cases", json.writeValueAsString(cases))
                .param("notes", truncate(notes))
                .update();
    }

    @Transactional(readOnly = true)
    public Optional<TestRun> latest(long repositoryId) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + """
                         FROM test_runs
                        WHERE repository_id = :repoId
                        ORDER BY created_at DESC
                        LIMIT 1
                        """)
                .param("repoId", repositoryId)
                .query(this::mapRun)
                .optional()
                .map(this::withSuites);
    }

    /** The run a retrying job should reuse, rather than leaving an orphan behind. */
    @Transactional(readOnly = true)
    public Optional<Long> latestRunningId(long repositoryId) {
        return jdbc.sql("""
                        SELECT id FROM test_runs
                         WHERE repository_id = :repoId AND status = 'RUNNING'
                         ORDER BY created_at DESC LIMIT 1
                        """)
                .param("repoId", repositoryId)
                .query(Long.class)
                .optional();
    }

    @Transactional(readOnly = true)
    public Optional<TestRun> find(long runId) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM test_runs WHERE id = :id")
                .param("id", runId)
                .query(this::mapRun)
                .optional()
                .map(this::withSuites);
    }

    private TestRun withSuites(TestRun run) {
        List<TestRun.GeneratedSuite> suites = jdbc.sql("""
                        SELECT id, target_path, framework, test_path, code, cases,
                               executed, passed, output, repair_attempts, notes
                          FROM generated_tests
                         WHERE test_run_id = :runId
                         ORDER BY id
                        """)
                .param("runId", run.id())
                .query((rs, rowNum) -> new TestRun.GeneratedSuite(
                        rs.getLong("id"),
                        rs.getString("target_path"),
                        rs.getString("framework"),
                        rs.getString("test_path"),
                        rs.getString("code"),
                        readJson(rs.getString("cases"), CASES),
                        rs.getBoolean("executed"),
                        rs.getBoolean("passed"),
                        rs.getString("output"),
                        rs.getInt("repair_attempts"),
                        rs.getString("notes")))
                .list();

        return new TestRun(run.id(), run.repositoryId(), run.userId(), run.status(),
                run.targetPaths(), suites, run.errorMessage(), run.createdAt(), run.finishedAt());
    }

    private TestRun mapRun(ResultSet rs, int rowNum) throws SQLException {
        return new TestRun(
                rs.getLong("id"),
                rs.getLong("repository_id"),
                rs.getObject("user_id", Long.class),
                TestRun.Status.valueOf(rs.getString("status")),
                readJson(rs.getString("target_paths"), PATHS),
                List.of(),
                rs.getString("error_message"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class));
    }

    /**
     * A run whose JSON will not parse still has its generated code, which is the
     * part that took the money to produce. Losing the case list is a degraded
     * read; throwing would make the whole run unopenable.
     */
    private <T> List<T> readJson(String raw, TypeReference<List<T>> type) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(raw, type);
        } catch (RuntimeException ex) {
            log.warn("Could not deserialise a stored test column; returning empty", ex);
            return List.of();
        }
    }

    private static String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= 8000 ? text : text.substring(0, 8000) + "…";
    }
}
