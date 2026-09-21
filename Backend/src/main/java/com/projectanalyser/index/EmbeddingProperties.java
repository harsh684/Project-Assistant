package com.projectanalyser.index;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param batchSize        upper bound on inputs per request
 * @param maxBatchTokens   token ceiling per request. This, not {@code batchSize},
 *                         is what actually decides batch size on code: thirty-two
 *                         chunks of a dense Java file is several times the free
 *                         tier's whole per-minute allowance, so a fixed count can
 *                         produce a request that no amount of retrying will ever
 *                         get accepted
 * @param tokensPerMinute  the account's token budget, with headroom. Voyage
 *                         allows about 10k/min without a payment method
 * @param requestsPerMinute the account's request budget, with headroom
 * @param dimensions       must match the vector(n) column in the schema
 * @param maxRetries       attempts before giving up on a batch
 */
@ConfigurationProperties(prefix = "embedding")
public record EmbeddingProperties(
        String apiKey,
        String model,
        String baseUrl,
        int batchSize,
        int maxBatchTokens,
        int tokensPerMinute,
        int requestsPerMinute,
        int dimensions,
        int maxRetries,
        Duration retryBackoff
) {
    public EmbeddingProperties {
        if (maxBatchTokens > tokensPerMinute) {
            // A batch larger than the whole per-minute budget can never be sent,
            // and the symptom - every attempt returning 429 until the job fails -
            // looks exactly like a bad API key. Refuse at startup instead.
            throw new IllegalArgumentException(
                    "embedding.max-batch-tokens (%d) exceeds embedding.tokens-per-minute (%d); "
                            .formatted(maxBatchTokens, tokensPerMinute)
                            + "no request that large could ever succeed.");
        }
    }
}
