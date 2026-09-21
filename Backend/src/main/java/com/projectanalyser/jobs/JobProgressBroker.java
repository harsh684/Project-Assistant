package com.projectanalyser.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Fans job progress out to browsers watching a repository.
 *
 * In-memory and therefore per-instance: with more than one app node a client
 * connected to node A would not see progress from node B. The fix at that point
 * is Redis pub/sub behind this same interface - deliberately deferred, because
 * it buys nothing until there is a second node.
 */
@Component
public class JobProgressBroker {

    private static final Logger log = LoggerFactory.getLogger(JobProgressBroker.class);

    public record ProgressEvent(long jobId, String status, String phase, int percent, String error) {}

    private final Map<Long, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    public SseEmitter subscribe(long repositoryId) {
        SseEmitter emitter = new SseEmitter(Duration.ofMinutes(30).toMillis());
        subscribers.computeIfAbsent(repositoryId, key -> new CopyOnWriteArrayList<>()).add(emitter);

        // Every terminal path must detach, or the list grows without bound.
        emitter.onCompletion(() -> remove(repositoryId, emitter));
        emitter.onTimeout(() -> remove(repositoryId, emitter));
        emitter.onError(ex -> remove(repositoryId, emitter));
        return emitter;
    }

    public void publish(long repositoryId, ProgressEvent event) {
        List<SseEmitter> emitters = subscribers.get(repositoryId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("progress").data(event));
            } catch (IOException | IllegalStateException ex) {
                // The client hung up, or the response is already committed.
                // Neither is worth a stack trace; just stop tracking it.
                log.debug("Dropping dead SSE subscriber for repository {}", repositoryId);
                remove(repositoryId, emitter);
            }
        }
    }

    private void remove(long repositoryId, SseEmitter emitter) {
        List<SseEmitter> emitters = subscribers.get(repositoryId);
        if (emitters != null) {
            emitters.remove(emitter);
            subscribers.remove(repositoryId, List.of());
        }
    }
}
