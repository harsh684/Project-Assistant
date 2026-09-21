package com.projectanalyser.chat.api;

import com.projectanalyser.chat.ChatAnswer;
import com.projectanalyser.chat.ChatService;
import com.projectanalyser.common.error.ApplicationException;
import com.projectanalyser.llm.ToolLoopSink;
import com.projectanalyser.tools.ToolInvocation;
import com.projectanalyser.user.CurrentUser;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@RestController
@RequestMapping("/api")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    /**
     * Generous: a tool loop over a large repository legitimately takes minutes,
     * and a timeout that fires mid-answer is indistinguishable from a crash.
     */
    private static final Duration STREAM_TIMEOUT = Duration.ofMinutes(10);

    private final ChatService chat;
    private final CurrentUser currentUser;

    /**
     * One virtual thread per streaming request.
     *
     * The work is almost entirely waiting on the Anthropic API, so the thread
     * spends its life blocked - which on a virtual thread costs a few hundred
     * bytes rather than a megabyte of stack. This is the concrete reason the
     * project is Spring MVC rather than WebFlux (ADR-2): the loop reads as
     * straight-line code and still scales.
     */
    private final ExecutorService streamExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public ChatController(ChatService chat, CurrentUser currentUser) {
        this.chat = chat;
        this.currentUser = currentUser;
    }

    /* --------------------------------------------------------------- stream */

    @PostMapping(value = "/repos/{repositoryId}/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@AuthenticationPrincipal OAuth2User principal,
                           @PathVariable Long repositoryId,
                           @Valid @RequestBody ChatRequest request,
                           HttpServletResponse response) {

        Long userId = currentUser.requireId(principal);

        // Without this a reverse proxy buffers the whole response and delivers it
        // in one lump at the end, which looks exactly like a broken stream.
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache, no-transform");

        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT.toMillis());
        streamExecutor.execute(() -> run(emitter, userId, repositoryId, request));
        return emitter;
    }

    private void run(SseEmitter emitter, Long userId, Long repositoryId, ChatRequest request) {
        EmitterSink sink = new EmitterSink(emitter);
        try {
            ChatAnswer answer = chat.ask(userId, repositoryId, request.conversationId(),
                    request.message(), sink);

            sink.send("done", new ChatEvents.Done(
                    answer.conversationId(),
                    answer.messageId(),
                    answer.stopReason(),
                    answer.citations(),
                    answer.costUsd(),
                    answer.usage().inputTokens(),
                    answer.usage().outputTokens(),
                    answer.usage().cacheReadTokens(),
                    answer.cacheHit(),
                    answer.truncated(),
                    answer.iterations()));
            complete(emitter);

        } catch (ApplicationException ex) {
            // A deliberate failure - budget exhausted, repository still indexing -
            // whose message was written to be read by a person.
            log.debug("Chat rejected for repository {}: {}", repositoryId, ex.getMessage());
            fail(emitter, sink, ex.getMessage());

        } catch (Exception ex) {
            log.error("Chat failed for repository {}", repositoryId, ex);
            fail(emitter, sink, "The answer could not be completed. Please try again.");
        }
    }

    /**
     * Errors go out as an SSE event, not an HTTP status.
     *
     * By the time a tool loop fails, the headers were sent long ago and the
     * client is already reading a 200. Completing the emitter with an error drops
     * the connection and leaves the UI with a half-written answer and no
     * explanation of why it stopped.
     */
    private void fail(SseEmitter emitter, EmitterSink sink, String message) {
        sink.send("error", new ChatEvents.Failed(message));
        complete(emitter);
    }

    private static void complete(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // Already closed from the container side; there is nothing left to do.
        }
    }

    /* -------------------------------------------------------- conversations */

    @GetMapping("/repos/{repositoryId}/conversations")
    public List<ConversationResponse> conversations(@AuthenticationPrincipal OAuth2User principal,
                                                    @PathVariable Long repositoryId) {
        return chat.conversations(currentUser.requireId(principal), repositoryId).stream()
                .map(ConversationResponse::from)
                .toList();
    }

    @PostMapping("/repos/{repositoryId}/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationResponse start(@AuthenticationPrincipal OAuth2User principal,
                                      @PathVariable Long repositoryId,
                                      @RequestBody(required = false) ChatRequest request) {
        String title = request == null ? null : request.message();
        return ConversationResponse.from(
                chat.startConversation(currentUser.requireId(principal), repositoryId, title));
    }

    @GetMapping("/conversations/{conversationId}/messages")
    public List<ConversationResponse.Message> messages(@AuthenticationPrincipal OAuth2User principal,
                                                       @PathVariable Long conversationId) {
        return chat.transcript(currentUser.requireId(principal), conversationId).stream()
                .map(ConversationResponse.Message::from)
                .toList();
    }

    @DeleteMapping("/conversations/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal OAuth2User principal,
                       @PathVariable Long conversationId) {
        chat.deleteConversation(currentUser.requireId(principal), conversationId);
    }

    /* ------------------------------------------------------------- plumbing */

    /**
     * Writes loop events to the browser, and stops caring once the browser stops
     * listening.
     *
     * A disconnect deliberately does <em>not</em> abort the loop. The tokens for
     * the turn in flight are already bought and the answer is still worth
     * persisting - closing a tab should cost the user nothing but the live view,
     * and they will find the finished answer waiting when they come back.
     */
    private static final class EmitterSink implements ToolLoopSink {

        private final SseEmitter emitter;
        private volatile boolean connected = true;

        private EmitterSink(SseEmitter emitter) {
            this.emitter = emitter;
            emitter.onCompletion(() -> connected = false);
            emitter.onTimeout(() -> connected = false);
            emitter.onError(ex -> connected = false);
        }

        @Override
        public void onText(String delta) {
            send("text_delta", new ChatEvents.TextDelta(delta));
        }

        @Override
        public void onToolCall(String name, String argument) {
            send("tool_use", new ChatEvents.ToolUse(name, argument));
        }

        @Override
        public void onToolResult(ToolInvocation invocation) {
            send("tool_result", ChatEvents.ToolResult.from(invocation));
        }

        void send(String event, Object payload) {
            if (!connected) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().name(event).data(payload, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                // The client hung up, or the response is already committed. Stop
                // writing; the loop carries on and the answer still gets stored.
                connected = false;
                log.debug("SSE subscriber went away mid-answer");
            }
        }
    }
}
