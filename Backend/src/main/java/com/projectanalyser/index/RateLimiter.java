package com.projectanalyser.index;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * A sliding-window limiter over two budgets at once: requests per minute and
 * tokens per minute.
 *
 * Voyage enforces both, and on an account with no payment method both are low -
 * a few requests and around ten thousand tokens per minute. Retrying on 429 is
 * not enough on its own: the provider paces the limit, not the caller, so an
 * unpaced client spends its attempts discovering a limit it could have stayed
 * under, and a large enough batch can never succeed however many times it is
 * retried. Waiting before the call costs the same wall-clock time and always
 * works.
 *
 * <p>Both windows are 60 seconds and both are checked, because the two run out
 * at different times: a run of small batches exhausts the request budget while
 * the token budget is barely touched, and one large batch does the reverse.
 *
 * <p>Not thread-safe by accident - it is synchronised, and deliberately shared,
 * because the limit belongs to the account rather than to a caller. Two
 * ingestion jobs running at once must queue behind the same budget or they
 * simply rate-limit each other.
 */
class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private static final Duration WINDOW = Duration.ofSeconds(60);

    private record Spend(long atMillis, int tokens) {}

    private final int requestsPerMinute;
    private final int tokensPerMinute;
    private final Deque<Spend> window = new ArrayDeque<>();

    RateLimiter(int requestsPerMinute, int tokensPerMinute) {
        this.requestsPerMinute = Math.max(1, requestsPerMinute);
        this.tokensPerMinute = Math.max(1, tokensPerMinute);
    }

    /**
     * Blocks until a request of this size fits in both budgets, then records it.
     *
     * @throws InterruptedException if the job is shutting down, which must
     *                              propagate rather than be swallowed - a worker
     *                              asked to stop should stop, not finish its
     *                              remaining minutes of paced requests
     */
    void acquire(int tokens) throws InterruptedException {
        while (true) {
            long waitMillis = tryReserve(tokens);
            if (waitMillis <= 0) {
                return;
            }
            // Slept outside the lock on purpose. A virtual thread that blocks
            // inside a synchronized block pins its carrier on Java 21, and
            // holding the monitor for the whole minute would serialise every
            // other caller behind this one for no reason - the reservation
            // itself takes microseconds.
            Thread.sleep(waitMillis);
        }
    }

    /**
     * @return 0 when the request was reserved, otherwise how long to wait before
     *         asking again
     */
    private synchronized long tryReserve(int tokens) {
        long now = System.currentTimeMillis();
        prune(now);

        int usedTokens = window.stream().mapToInt(Spend::tokens).sum();
        // An empty window admits any size: a single request larger than the
        // whole budget can never fit, and refusing it forever is worse than
        // sending it and letting the provider decide.
        boolean tokensFit = window.isEmpty() || usedTokens + tokens <= tokensPerMinute;
        boolean requestsFit = window.size() < requestsPerMinute;

        if (tokensFit && requestsFit) {
            window.addLast(new Spend(now, tokens));
            return 0;
        }

        // Wait exactly until the oldest spend leaves the window: anything
        // shorter wakes to find the same answer, anything longer wastes time
        // that was already paid for.
        long waitMillis = window.getFirst().atMillis() + WINDOW.toMillis() - now + 50;
        log.debug("Rate limit: waiting {} ms ({} req, {} tokens in window)",
                waitMillis, window.size(), usedTokens);
        return Math.max(50, waitMillis);
    }

    /**
     * Notes that the provider rejected a request anyway.
     *
     * The window is filled so that the next caller waits it out rather than
     * immediately trying again. Local accounting can only ever approximate the
     * provider's, and a 429 is the provider saying the approximation was wrong.
     */
    synchronized void penalise() {
        long now = System.currentTimeMillis();
        prune(now);
        window.addLast(new Spend(now, tokensPerMinute));
    }

    private void prune(long now) {
        long cutoff = now - WINDOW.toMillis();
        while (!window.isEmpty() && window.getFirst().atMillis() < cutoff) {
            window.removeFirst();
        }
    }
}
