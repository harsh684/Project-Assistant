package com.projectanalyser.llm;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * What a call costs, in dollars.
 *
 * Rates are per million tokens, from Anthropic's published pricing. Cache reads
 * bill at 0.1x the input rate and 5-minute cache writes at 1.25x, which is the
 * whole reason prompt caching is worth engineering for: the repository map is
 * re-sent on every turn of every conversation, and at 0.1x it is nearly free.
 *
 * An unknown model falls back to the most expensive rate on the list rather than
 * to zero. A cost estimate that is too high makes someone look; one that is
 * silently zero makes the budget guard stop working, which is the failure that
 * actually costs money.
 */
public final class ModelPricing {

    private record Rate(BigDecimal inputPerMTok, BigDecimal outputPerMTok) {}

    private static final BigDecimal MILLION = new BigDecimal("1000000");
    private static final BigDecimal CACHE_READ_MULTIPLIER = new BigDecimal("0.10");
    private static final BigDecimal CACHE_WRITE_MULTIPLIER = new BigDecimal("1.25");

    private static final Map<String, Rate> RATES = Map.of(
            "claude-opus-5", new Rate(new BigDecimal("5.00"), new BigDecimal("25.00")),
            "claude-sonnet-5", new Rate(new BigDecimal("2.00"), new BigDecimal("10.00")),
            "claude-haiku-4-5", new Rate(new BigDecimal("1.00"), new BigDecimal("5.00")));

    private static final Rate FALLBACK = new Rate(new BigDecimal("5.00"), new BigDecimal("25.00"));

    private ModelPricing() {
    }

    public static BigDecimal costOf(String model, TokenUsage usage) {
        Rate rate = rateFor(model);
        BigDecimal input = rate.inputPerMTok();

        BigDecimal total = input.multiply(BigDecimal.valueOf(usage.inputTokens()))
                .add(rate.outputPerMTok().multiply(BigDecimal.valueOf(usage.outputTokens())))
                .add(input.multiply(CACHE_READ_MULTIPLIER)
                        .multiply(BigDecimal.valueOf(usage.cacheReadTokens())))
                .add(input.multiply(CACHE_WRITE_MULTIPLIER)
                        .multiply(BigDecimal.valueOf(usage.cacheWriteTokens())));

        return total.divide(MILLION, 6, RoundingMode.HALF_UP);
    }

    /**
     * Model ids may carry a date suffix. Matching on prefix means a pinned
     * snapshot is priced as its family rather than dropping to the fallback.
     */
    private static Rate rateFor(String model) {
        if (model == null) {
            return FALLBACK;
        }
        Rate exact = RATES.get(model);
        if (exact != null) {
            return exact;
        }
        return RATES.entrySet().stream()
                .filter(entry -> model.startsWith(entry.getKey()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(FALLBACK);
    }
}
