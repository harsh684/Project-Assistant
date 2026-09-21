package com.projectanalyser.chat;

import com.projectanalyser.llm.ToolLoopSink;
import com.projectanalyser.tools.ToolInvocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole Phase 2 path, against the real API and a real index.
 *
 * <p>The unit suite covers every piece in isolation and cannot cover the thing
 * that actually breaks: whether the model, given these tools and this prompt,
 * investigates and then cites what it found. That only shows up end to end.
 *
 * <p>The second assertion is the one worth the money. It asks a follow-up in the
 * same conversation and requires the repository map to come back from cache -
 * the production path, not the synthetic prefix {@code PromptCachingIT} uses.
 * Caching fails silently and it is the largest cost lever in the system, so it
 * gets a test that exercises it exactly as chat does.
 *
 * <pre>
 *   RUN_PAID_TESTS=true EVAL_REPOSITORY_ID=1 ./gradlew test --tests '*ChatSmokeIT'
 * </pre>
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "RUN_PAID_TESTS", matches = "true")
@EnabledIfEnvironmentVariable(named = "EVAL_REPOSITORY_ID", matches = "\\d+")
class ChatSmokeIT {

    private static final Logger log = LoggerFactory.getLogger(ChatSmokeIT.class);

    @Autowired
    private ChatService chat;

    private record Capture(List<ToolInvocation> tools, StringBuilder text) implements ToolLoopSink {

        Capture() {
            this(new ArrayList<>(), new StringBuilder());
        }

        @Override
        public void onText(String delta) {
            text.append(delta);
        }

        @Override
        public void onToolCall(String name, String argument) {
        }

        @Override
        public void onToolResult(ToolInvocation invocation) {
            tools.add(invocation);
        }
    }

    @Test
    @DisplayName("answers from the index, cites real files, and caches the map on the follow-up")
    void answersAndCaches() {
        long repositoryId = Long.parseLong(System.getenv("EVAL_REPOSITORY_ID"));
        long userId = Long.parseLong(System.getenv().getOrDefault("EVAL_USER_ID", "1"));

        Capture first = new Capture();
        ChatAnswer answer = chat.ask(userId, repositoryId, null,
                "How does the owner search work end to end?", first);

        log.info("Answer ({} chars, {} tool calls, ${}):\n{}",
                answer.content().length(), answer.toolTrace().size(), answer.costUsd(), answer.content());

        assertThat(answer.content()).isNotBlank();

        assertThat(answer.toolTrace())
                .withFailMessage("The model answered without calling a single tool. Either the tool "
                        + "schemas did not reach the request, or the seeded context is so large that "
                        + "it never needed to look - both are worth knowing about.")
                .isNotEmpty();

        // Citations are verified against the index before they get here, so a
        // non-empty list means the answer pointed at files that genuinely exist.
        assertThat(answer.citations())
                .withFailMessage("No citation in the answer resolved to an indexed file. Either the "
                        + "model cited nothing, or every path it cited was fabricated.")
                .isNotEmpty();

        assertThat(answer.costUsd())
                .withFailMessage("The call cost nothing, which means usage was not recorded - the "
                        + "budget guard is reading from a ledger that is not being written.")
                .isPositive();

        // --- the follow-up: same conversation, so the prefix is unchanged ----
        Capture second = new Capture();
        ChatAnswer followUp = chat.ask(userId, repositoryId, answer.conversationId(),
                "Which of those files would I change to add a search by city?", second);

        assertThat(followUp.conversationId()).isEqualTo(answer.conversationId());

        assertThat(followUp.cacheHit())
                .withFailMessage("The follow-up read nothing from the prompt cache "
                        + "(cache_read_input_tokens=0) although the repository map and tool schemas "
                        + "were identical. Every turn of every conversation is paying full price.")
                .isTrue();

        AtomicInteger failures = new AtomicInteger();
        followUp.toolTrace().stream().filter(ToolInvocation::error).forEach(t -> failures.incrementAndGet());
        log.info("Follow-up: {} tool calls ({} errored), cacheRead={}, ${}",
                followUp.toolTrace().size(), failures.get(),
                followUp.usage().cacheReadTokens(), followUp.costUsd());
    }
}
