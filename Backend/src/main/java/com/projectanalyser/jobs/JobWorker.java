package com.projectanalyser.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Polls the job table and dispatches to handlers.
 *
 * Runs on virtual threads: the work is overwhelmingly waiting - on git, on the
 * toolbox sidecar, on Voyage, on Anthropic - so a blocking loop per job costs
 * almost nothing and keeps handler code straightforwardly imperative.
 *
 * SmartLifecycle rather than @Scheduled so that shutdown is explicit: Spring
 * calls stop() before the datasource closes, which lets in-flight jobs finish or
 * be released rather than dying mid-transaction.
 */
@Component
public class JobWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(JobWorker.class);

    private final JobStore store;
    private final JobProperties properties;
    private final JobProgressBroker broker;
    private final Map<JobType, JobHandler> handlers = new EnumMap<>(JobType.class);
    private final String workerId = UUID.randomUUID().toString().substring(0, 8);
    private final List<Thread> threads = new ArrayList<>();

    private volatile boolean running;

    public JobWorker(JobStore store,
                     JobProperties properties,
                     JobProgressBroker broker,
                     List<JobHandler> discoveredHandlers) {
        this.store = store;
        this.properties = properties;
        this.broker = broker;
        for (JobHandler handler : discoveredHandlers) {
            JobHandler previous = handlers.put(handler.type(), handler);
            if (previous != null) {
                throw new IllegalStateException(
                        "Two handlers registered for " + handler.type() + ": "
                                + previous.getClass().getName() + " and " + handler.getClass().getName());
            }
        }
    }

    @Override
    public void start() {
        running = true;
        for (int i = 0; i < properties.concurrency(); i++) {
            threads.add(Thread.ofVirtual()
                    .name("job-worker-" + workerId + "-" + i)
                    .start(this::pollLoop));
        }
        threads.add(Thread.ofVirtual()
                .name("job-reaper-" + workerId)
                .start(this::reaperLoop));
        log.info("Job worker {} started with concurrency {} and handlers {}",
                workerId, properties.concurrency(), handlers.keySet());
    }

    @Override
    public void stop() {
        running = false;
        threads.forEach(Thread::interrupt);
        for (Thread thread : threads) {
            try {
                thread.join(TimeUnit.SECONDS.toMillis(10));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        threads.clear();
        log.info("Job worker {} stopped", workerId);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Start late and stop early, so the datasource outlives the workers. */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    private void pollLoop() {
        while (running) {
            boolean workedThisPass = false;
            try {
                Optional<Job> claimed = store.claimNext(workerId);
                if (claimed.isPresent()) {
                    workedThisPass = true;
                    execute(claimed.get());
                }
            } catch (Exception ex) {
                // A failure to claim (database blip) must not kill the loop.
                log.error("Job polling failed; backing off", ex);
            }
            if (!workedThisPass && !sleep(properties.pollInterval())) {
                return;
            }
        }
    }

    private void reaperLoop() {
        Duration interval = properties.stuckAfter().dividedBy(2);
        while (running) {
            if (!sleep(interval)) {
                return;
            }
            try {
                int reclaimed = store.requeueStuckJobs(properties.stuckAfter());
                if (reclaimed > 0) {
                    log.warn("Requeued {} job(s) abandoned by a departed worker", reclaimed);
                }
            } catch (Exception ex) {
                log.error("Stuck-job sweep failed", ex);
            }
        }
    }

    private void execute(Job job) {
        JobHandler handler = handlers.get(job.type());
        if (handler == null) {
            log.error("No handler registered for {}; failing job {}", job.type(), job.id());
            store.markFailed(job.id(), "No handler registered for " + job.type(), Duration.ZERO, false);
            return;
        }

        long startedNanos = System.nanoTime();
        log.info("Job {} ({}) started, attempt {}/{}",
                job.id(), job.type(), job.attempts(), job.maxAttempts());
        try {
            handler.handle(new BroadcastingContext(job));
            store.markSucceeded(job.id());
            publish(job, JobStatus.SUCCEEDED, "done", 100, null);
            log.info("Job {} succeeded in {} ms", job.id(), elapsedMillis(startedNanos));
        } catch (Exception ex) {
            boolean retry = job.canRetry();
            // Attempt N waits 2^N times the base: a transient upstream gets a
            // second chance quickly, a persistently broken one is not hammered.
            Duration backoff = properties.retryBackoff().multipliedBy(1L << Math.min(job.attempts(), 6));
            store.markFailed(job.id(), describe(ex), backoff, retry);
            publish(job, retry ? JobStatus.QUEUED : JobStatus.FAILED, "failed", job.progressPct(), describe(ex));
            log.error("Job {} failed after {} ms ({}), retry={}",
                    job.id(), elapsedMillis(startedNanos), describe(ex), retry, ex);
        }
    }

    private void publish(Job job, JobStatus status, String phase, int percent, String error) {
        if (job.repositoryId() != null) {
            broker.publish(job.repositoryId(),
                    new JobProgressBroker.ProgressEvent(job.id(), status.name(), phase, percent, error));
        }
    }

    /** @return false if the thread was interrupted and the loop should exit */
    private boolean sleep(Duration duration) {
        try {
            Thread.sleep(duration);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static long elapsedMillis(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }

    private static String describe(Exception ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank()
                ? ex.getClass().getSimpleName()
                : ex.getClass().getSimpleName() + ": " + message;
    }

    /** Writes progress to the database and pushes it to any watching browser. */
    private final class BroadcastingContext implements JobContext {

        private final Job job;

        private BroadcastingContext(Job job) {
            this.job = job;
        }

        @Override
        public long jobId() {
            return job.id();
        }

        @Override
        public Long repositoryId() {
            return job.repositoryId();
        }

        @Override
        public void progress(String phase, int percent) {
            int clamped = Math.clamp(percent, 0, 100);
            store.updateProgress(job.id(), phase, clamped);
            publish(job, JobStatus.RUNNING, phase, clamped, null);
        }
    }
}
