package com.projectanalyser.index;

import com.projectanalyser.common.error.ExternalServiceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Voyage AI embeddings.
 *
 * A code-trained embedding model rather than a general-purpose one, because
 * Anthropic ships no embeddings API and code similarity is a different problem
 * from prose similarity - identifiers, not synonyms.
 *
 * <h2>Staying inside a free account's limits</h2>
 * Voyage caps both requests and <em>tokens</em> per minute, and without a
 * payment method the token cap is the one that bites: roughly 10k a minute,
 * which a batch of thirty-two dense source chunks exceeds on its own. Such a
 * batch fails every retry and then fails the whole ingestion, with a 429 that
 * reads like a transient problem and is not one.
 *
 * <p>So batches are built by token estimate rather than by count, and paced
 * through a shared {@link RateLimiter} before they are sent. Retrying on 429
 * remains, as the safety net it should have been all along rather than the
 * primary mechanism.
 */
@Component
public class VoyageEmbeddingClient implements EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(VoyageEmbeddingClient.class);

    /**
     * Characters per token, used for both estimating and truncating.
     *
     * One constant for both on purpose - they have to agree, or a truncated text
     * lands on the wrong side of the ceiling it was truncated to fit.
     */
    private static final int CHARS_PER_TOKEN = 3;

    record EmbeddingRequest(
            List<String> input,
            String model,
            String input_type,
            int output_dimension
    ) {}

    record EmbeddingDatum(int index, List<Double> embedding) {}

    record EmbeddingResponse(List<EmbeddingDatum> data) {}

    private final RestClient client;
    private final EmbeddingProperties properties;
    private final RateLimiter limiter;

    public VoyageEmbeddingClient(RestClient.Builder builder, EmbeddingProperties properties) {
        this.properties = properties;
        this.limiter = new RateLimiter(properties.requestsPerMinute(), properties.tokensPerMinute());
        this.client = builder
                .baseUrl(properties.baseUrl())
                .defaultHeader("Authorization", "Bearer " + properties.apiKey())
                .build();
    }

    @Override
    public int dimensions() {
        return properties.dimensions();
    }

    @Override
    public List<float[]> embedDocuments(List<String> texts, IntConsumer onProgress) {
        List<float[]> all = new ArrayList<>(texts.size());
        long startedNanos = System.nanoTime();

        for (List<String> batch : batches(texts)) {
            all.addAll(callWithRetry(batch, "document"));
            onProgress.accept(all.size());
        }

        log.info("Embedded {} chunks in {} batches over {} s",
                all.size(), batchCount(texts), (System.nanoTime() - startedNanos) / 1_000_000_000);
        return all;
    }

    @Override
    public float[] embedQuery(String text) {
        // Asymmetric embedding: queries and documents are encoded differently,
        // and using the wrong input_type measurably degrades retrieval.
        return callWithRetry(List.of(truncate(text)), "query").getFirst();
    }

    /* --------------------------------------------------------------- batching */

    /**
     * Groups inputs so that no request exceeds either the token ceiling or the
     * input count.
     *
     * A single text over the ceiling is truncated and sent alone rather than
     * skipped: a chunk that cannot be embedded is a chunk that never appears in
     * a semantic search, and a silently missing file is a much worse failure
     * than a chunk whose vector was computed from its first few thousand tokens.
     */
    private List<List<String>> batches(List<String> texts) {
        List<List<String>> batches = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentTokens = 0;

        for (String text : texts) {
            String capped = truncate(text);
            int tokens = estimateTokens(capped);

            boolean full = !current.isEmpty()
                    && (current.size() >= properties.batchSize()
                    || currentTokens + tokens > properties.maxBatchTokens());
            if (full) {
                batches.add(current);
                current = new ArrayList<>();
                currentTokens = 0;
            }
            current.add(capped);
            currentTokens += tokens;
        }
        if (!current.isEmpty()) {
            batches.add(current);
        }
        return batches;
    }

    private int batchCount(List<String> texts) {
        return batches(texts).size();
    }

    /**
     * Caps a single text at the per-request ceiling.
     *
     * Uses the same characters-per-token ratio as the estimate, which is the
     * whole point of the shared constant. With truncation at four characters per
     * token and estimation at three, a truncated chunk came out estimated at
     * 5333 tokens against a 4000-token ceiling - so it could only ever be sent
     * alone, and being over half the per-minute budget it also blocked the rest
     * of that minute. The symptom was an embedding step crawling at one batch a
     * minute with no rate-limit rejection to explain it.
     */
    private String truncate(String text) {
        int maxChars = properties.maxBatchTokens() * CHARS_PER_TOKEN;
        return text.length() <= maxChars ? text : text.substring(0, maxChars);
    }

    /**
     * Three characters per token, not the four the chunker uses.
     *
     * Four is a reasonable average for prose and too generous for source code,
     * which is dense in punctuation, camelCase splits and indentation - all of
     * which tokenize badly. Under-estimating is not a rounding error here: it
     * makes the limiter admit a batch the provider then rejects, and the retry
     * costs a whole minute. The estimate only has to be safe, so it errs low and
     * the headroom in tokens-per-minute absorbs the rest.
     */
    private static int estimateTokens(String text) {
        return Math.max(1, text.length() / CHARS_PER_TOKEN);
    }

    /* ---------------------------------------------------------------- calling */

    private List<float[]> callWithRetry(List<String> batch, String inputType) {
        int tokens = batch.stream().mapToInt(VoyageEmbeddingClient::estimateTokens).sum();
        RuntimeException last = null;

        for (int attempt = 1; attempt <= properties.maxRetries(); attempt++) {
            try {
                // Waiting for room before the call, rather than discovering there
                // was none after it.
                limiter.acquire(tokens);
                return call(batch, inputType);

            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new ExternalServiceException("voyage", "Embedding interrupted", interrupted);

            } catch (RestClientException ex) {
                last = ex;
                boolean rateLimited = ex instanceof HttpClientErrorException.TooManyRequests;
                if (rateLimited) {
                    // Local accounting was optimistic. Burn the window so the
                    // next attempt starts from a clean minute.
                    limiter.penalise();
                }
                if (attempt == properties.maxRetries()) {
                    break;
                }
                long waitMillis = properties.retryBackoff().toMillis() * (1L << (attempt - 1));
                // The exception is logged, not just its shape: without it a 401 for
                // a bad key and a 429 for rate limiting are indistinguishable in the
                // log, and both surface as the same generic failure at the end.
                log.warn("Embedding batch of {} inputs (~{} tokens) failed (attempt {}/{}), retrying in {} ms",
                        batch.size(), tokens, attempt, properties.maxRetries(), waitMillis, ex);
                try {
                    Thread.sleep(waitMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new ExternalServiceException("voyage", "Embedding interrupted", interrupted);
                }
            }
        }
        throw new ExternalServiceException("voyage",
                "Could not embed a batch of %d inputs (~%d tokens) after %d attempts. "
                        .formatted(batch.size(), tokens, properties.maxRetries())
                        + "If this is a 429, lower embedding.max-batch-tokens or "
                        + "embedding.tokens-per-minute to match the account's actual limit.",
                last);
    }

    private List<float[]> call(List<String> batch, String inputType) {
        EmbeddingResponse response = client.post()
                .uri("/embeddings")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new EmbeddingRequest(batch, properties.model(), inputType, properties.dimensions()))
                .retrieve()
                .body(EmbeddingResponse.class);

        if (response == null || response.data() == null || response.data().size() != batch.size()) {
            throw new ExternalServiceException("voyage",
                    "Voyage returned " + (response == null || response.data() == null ? 0 : response.data().size())
                            + " embeddings for " + batch.size() + " inputs.", null);
        }
        // The API does not guarantee response order; index is authoritative.
        return response.data().stream()
                .sorted(Comparator.comparingInt(EmbeddingDatum::index))
                .map(VoyageEmbeddingClient::toFloatArray)
                .toList();
    }

    private static float[] toFloatArray(EmbeddingDatum datum) {
        List<Double> values = datum.embedding();
        float[] vector = new float[values.size()];
        for (int i = 0; i < values.size(); i++) {
            vector[i] = values.get(i).floatValue();
        }
        return vector;
    }
}
