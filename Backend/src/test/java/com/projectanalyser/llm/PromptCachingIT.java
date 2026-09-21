package com.projectanalyser.llm;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.TextBlockParam;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves prompt caching actually applies to the shape of request this
 * application sends.
 *
 * <p>The plan's risk register puts "prompt caching silently not applying" at high
 * likelihood for a reason: when it breaks, the request still succeeds, the
 * answer is still correct, and the only symptom is a bill roughly ten times what
 * it should be. There is no exception to catch and no log line to notice. The
 * only way to know is to read {@code cache_read_input_tokens} back and assert on
 * it, which is what this does.
 *
 * <p><strong>It spends real money</strong> - a fraction of a cent on Haiku - so
 * it is opt-in twice over: it needs {@code ANTHROPIC_API_KEY} and an explicit
 * {@code RUN_PAID_TESTS=true}. CI runs the rest of the suite without either.
 *
 * <pre>
 *   RUN_PAID_TESTS=true ./gradlew test --tests '*PromptCachingIT'
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "RUN_PAID_TESTS", matches = "true")
@EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
class PromptCachingIT {

    /**
     * Cheapest model that still exercises the caching path. Override with
     * CACHE_TEST_MODEL to verify against the model chat actually uses.
     */
    private static final String MODEL =
            System.getenv().getOrDefault("CACHE_TEST_MODEL", "claude-haiku-4-5");

    /**
     * Comfortably above every model's minimum cacheable prefix (512-4096 tokens
     * depending on the model). A prefix under the minimum is not cached and
     * reports nothing about it, which would make this test fail for a reason
     * that has nothing to do with the code under test.
     */
    private static final int PREFIX_TOKENS = 6000;

    @Test
    @DisplayName("a repeated system prefix is read from cache on the second call")
    void cacheIsReadOnTheSecondCall() {
        AnthropicClient client = AnthropicOkHttpClient.builder()
                .apiKey(System.getenv("ANTHROPIC_API_KEY"))
                .build();

        // Same two-block shape ClaudeClient sends: static instructions first,
        // repository map second, breakpoint on the second.
        List<TextBlockParam> system = List.of(
                TextBlockParam.builder().text(SystemPromptFixture.INSTRUCTIONS).build(),
                TextBlockParam.builder()
                        .text(SystemPromptFixture.repositoryMap(PREFIX_TOKENS))
                        .cacheControl(CacheControlEphemeral.builder().build())
                        .build());

        Message first = call(client, system, "Reply with the single word: ready.");
        Message second = call(client, system, "Reply with the single word: again.");

        long firstWrite = first.usage().cacheCreationInputTokens().orElse(0L);
        long secondRead = second.usage().cacheReadInputTokens().orElse(0L);

        assertThat(firstWrite)
                .withFailMessage("The first call wrote nothing to the cache (cache_creation_input_tokens=0). "
                        + "Either the prefix is under the model's minimum, or cache_control never "
                        + "reached the request.")
                .isPositive();

        assertThat(secondRead)
                .withFailMessage("The second call read nothing from the cache "
                        + "(cache_read_input_tokens=0) although the prefix was identical. "
                        + "Something is varying inside the cached prefix - this is the failure "
                        + "that costs ten times the money and reports nothing.")
                .isPositive();

        // The whole prefix should come from cache, not part of it: a partial read
        // means the breakpoint is in the wrong place.
        assertThat(second.usage().inputTokens())
                .withFailMessage("Second call still billed %d uncached input tokens against %d read "
                                + "from cache - the breakpoint is not covering the whole prefix.",
                        second.usage().inputTokens(), secondRead)
                .isLessThan(secondRead);
    }

    private static Message call(AnthropicClient client, List<TextBlockParam> system, String question) {
        return client.messages().create(MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(16L)
                .systemOfTextBlockParams(system)
                .addUserMessage(question)
                .build());
    }

    /**
     * Stands in for the real prompt without depending on Spring or a database.
     * The point under test is the request shape, not the wording.
     */
    private static final class SystemPromptFixture {

        static final String INSTRUCTIONS = """
                You are a code analysis assistant answering questions about one repository.
                Investigate with the tools before answering. Cite every claim as path:line.
                Never invent a file, symbol or line number.
                """;

        /** A deterministic stand-in for a repository map of roughly n tokens. */
        static String repositoryMap(int tokens) {
            StringBuilder out = new StringBuilder(tokens * 4);
            out.append("# Repository map: example/fixture\n");
            for (int i = 0; out.length() < tokens * 4; i++) {
                out.append("src/main/java/org/example/module").append(i % 40)
                        .append("/Component").append(i).append(".java\n")
                        .append("    class Component").append(i)
                        .append("  :1\n    method handle(Request request)  :12\n");
            }
            return out.toString();
        }
    }
}
