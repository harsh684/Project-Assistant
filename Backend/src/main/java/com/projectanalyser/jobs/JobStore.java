package com.projectanalyser.jobs;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Job persistence, written against JdbcClient because the claim is a single
 * statement whose semantics matter more than object mapping.
 */
@Repository
public class JobStore {

    private static final String COLUMNS = """
            id, type, repository_id, status, phase, progress_pct, attempts,
            max_attempts, error_message, worker_id, created_at, started_at, finished_at
            """;

    private final JdbcClient jdbc;

    public JobStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Job enqueue(JobType type, Long repositoryId) {
        return jdbc.sql("""
                        INSERT INTO jobs (type, repository_id)
                        VALUES (:type, :repositoryId)
                        RETURNING
                        """ + COLUMNS)
                .param("type", type.name())
                .param("repositoryId", repositoryId)
                .query(JobStore::mapJob)
                .single();
    }

    /**
     * Atomically take the oldest due job.
     *
     * SKIP LOCKED is what makes this safe to run from several workers at once:
     * a worker steps over rows another worker has locked rather than blocking on
     * them, so throughput scales with concurrency instead of serialising.
     */
    @Transactional
    public Optional<Job> claimNext(String workerId) {
        return jdbc.sql("""
                        UPDATE jobs
                        SET status     = 'RUNNING',
                            started_at = now(),
                            attempts   = attempts + 1,
                            worker_id  = :workerId,
                            phase      = 'starting',
                            error_message = NULL
                        WHERE id = (
                            SELECT id FROM jobs
                            WHERE status = 'QUEUED' AND run_after <= now()
                            ORDER BY created_at
                            FOR UPDATE SKIP LOCKED
                            LIMIT 1
                        )
                        RETURNING
                        """ + COLUMNS)
                .param("workerId", workerId)
                .query(JobStore::mapJob)
                .optional();
    }

    public void updateProgress(long jobId, String phase, int percent) {
        jdbc.sql("UPDATE jobs SET phase = :phase, progress_pct = :pct WHERE id = :id")
                .param("phase", phase)
                .param("pct", Math.clamp(percent, 0, 100))
                .param("id", jobId)
                .update();
    }

    public void markSucceeded(long jobId) {
        jdbc.sql("""
                        UPDATE jobs
                        SET status = 'SUCCEEDED', progress_pct = 100,
                            phase = 'done', finished_at = now()
                        WHERE id = :id
                        """)
                .param("id", jobId)
                .update();
    }

    /**
     * Records a failed attempt. If retries remain the job returns to QUEUED with
     * an exponential backoff; otherwise it is terminal.
     */
    public void markFailed(long jobId, String error, Duration backoff, boolean retry) {
        if (retry) {
            jdbc.sql("""
                            UPDATE jobs
                            SET status = 'QUEUED', error_message = :error,
                                run_after = now() + (:backoffSeconds * INTERVAL '1 second')
                            WHERE id = :id
                            """)
                    .param("error", truncate(error))
                    .param("backoffSeconds", backoff.toSeconds())
                    .param("id", jobId)
                    .update();
        } else {
            jdbc.sql("""
                            UPDATE jobs
                            SET status = 'FAILED', error_message = :error, finished_at = now()
                            WHERE id = :id
                            """)
                    .param("error", truncate(error))
                    .param("id", jobId)
                    .update();
        }
    }

    /**
     * Returns jobs abandoned by a worker that died mid-run.
     *
     * Without this a crash leaves rows stuck in RUNNING forever, and the unique
     * index on active jobs would then refuse every future ingestion of that repo.
     */
    public int requeueStuckJobs(Duration stuckAfter) {
        return jdbc.sql("""
                        UPDATE jobs
                        SET status = 'QUEUED', worker_id = NULL,
                            error_message = 'Reclaimed after worker went away'
                        WHERE status = 'RUNNING'
                          AND started_at < now() - (:seconds * INTERVAL '1 second')
                        """)
                .param("seconds", stuckAfter.toSeconds())
                .update();
    }

    public Optional<Job> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM jobs WHERE id = :id")
                .param("id", id)
                .query(JobStore::mapJob)
                .optional();
    }

    public List<Job> findByRepository(long repositoryId) {
        return jdbc.sql("SELECT " + COLUMNS
                        + " FROM jobs WHERE repository_id = :repoId ORDER BY created_at DESC LIMIT 20")
                .param("repoId", repositoryId)
                .query(JobStore::mapJob)
                .list();
    }

    public Optional<Job> findActive(long repositoryId, JobType type) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM jobs
                        WHERE repository_id = :repoId AND type = :type
                          AND status IN ('QUEUED', 'RUNNING')
                        """)
                .param("repoId", repositoryId)
                .param("type", type.name())
                .query(JobStore::mapJob)
                .optional();
    }

    private static String truncate(String error) {
        if (error == null) return null;
        return error.length() <= 4000 ? error : error.substring(0, 4000) + "… (truncated)";
    }

    private static Job mapJob(ResultSet rs, int rowNum) throws SQLException {
        Long repositoryId = rs.getObject("repository_id", Long.class);
        return new Job(
                rs.getLong("id"),
                JobType.valueOf(rs.getString("type")),
                repositoryId,
                JobStatus.valueOf(rs.getString("status")),
                rs.getString("phase"),
                rs.getInt("progress_pct"),
                rs.getInt("attempts"),
                rs.getInt("max_attempts"),
                rs.getString("error_message"),
                rs.getString("worker_id"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class));
    }
}
