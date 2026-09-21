package com.projectanalyser.index;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Batching, which is the part of the embeddings client that decides whether
 * indexing works at all on a free account.
 */
class VoyageEmbeddingClientTest {

    private static final int MAX_BATCH_TOKENS = 4000;

    private final VoyageEmbeddingClient client = new VoyageEmbeddingClient(
            RestClient.builder(),
            new EmbeddingProperties("key", "voyage-code-4", "http://localhost",
                    32, MAX_BATCH_TOKENS, 8000, 3, 1024, 6, Duration.ofSeconds(2)));

    @Test
    @DisplayName("no batch exceeds the token ceiling")
    void respectsTheTokenCeiling() {
        // 900 characters is ~300 estimated tokens, so about thirteen fit.
        List<String> texts = List.of(text(900), text(900), text(900), text(900), text(900),
                text(900), text(900), text(900), text(900), text(900),
                text(900), text(900), text(900), text(900), text(900));

        for (List<String> batch : batches(texts)) {
            int estimated = batch.stream().mapToInt(t -> t.length() / 3).sum();
            assertThat(estimated).isLessThanOrEqualTo(MAX_BATCH_TOKENS);
        }
    }

    @Test
    @DisplayName("a single oversized text is truncated to fit the ceiling, not past it")
    void truncatesToTheCeilingItWasTruncatedFor() {
        // The bug this guards: truncating at four characters per token while
        // estimating at three produced a text estimated at 5333 tokens against a
        // 4000-token ceiling. It could then only be sent alone, and being most
        // of the per-minute budget it stalled the minute after it too - with no
        // rate-limit rejection anywhere to explain the crawl.
        List<List<String>> batches = batches(List.of(text(200_000)));

        assertThat(batches).hasSize(1);
        int estimated = batches.getFirst().getFirst().length() / 3;
        assertThat(estimated).isLessThanOrEqualTo(MAX_BATCH_TOKENS);
    }

    @Test
    @DisplayName("the batch count cap still applies to many tiny inputs")
    void respectsTheInputCountCap() {
        List<String> tiny = java.util.Collections.nCopies(100, "x");

        assertThat(batches(tiny)).allSatisfy(batch -> assertThat(batch).hasSizeLessThanOrEqualTo(32));
    }

    @Test
    @DisplayName("a batch larger than the whole per-minute budget is refused at startup")
    void refusesAnImpossibleConfiguration() {
        // Such a request can never be accepted however many times it is retried,
        // and the symptom - every attempt returning 429 until the job fails -
        // looks exactly like a bad API key.
        assertThatThrownBy(() -> new EmbeddingProperties("key", "m", "http://localhost",
                32, 20_000, 10_000, 3, 1024, 6, Duration.ofSeconds(2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tokens-per-minute");
    }

    @SuppressWarnings("unchecked")
    private List<List<String>> batches(List<String> texts) {
        try {
            Method method = VoyageEmbeddingClient.class.getDeclaredMethod("batches", List.class);
            method.setAccessible(true);
            return (List<List<String>>) method.invoke(client, texts);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("batches(List) is the unit under test here", ex);
        }
    }

    private static String text(int chars) {
        return "a".repeat(chars);
    }
}
