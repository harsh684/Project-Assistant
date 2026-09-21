package com.projectanalyser.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/**
 * Records what every Anthropic call cost, and refuses calls that would exceed
 * a user's budget.
 *
 * The check is a SUM over this table rather than a running total on the user
 * row: a counter column would need updating in the same transaction as the call
 * it accounts for, and an API call is not transactional. Summing a few hundred
 * rows is cheap and cannot drift.
 *
 * This is deliberately a soft ceiling. It is evaluated before a call, not
 * during one, so a single expensive call can cross the line - it stops the
 * next one. Enforcing mid-stream would mean abandoning a half-written answer
 * to save a fraction of a cent.
 */
@Component
public class UsageLedger {

    private static final Logger log = LoggerFactory.getLogger(UsageLedger.class);

    private final JdbcClient jdbc;

    public UsageLedger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public BigDecimal spentBy(Long userId) {
        if (userId == null) {
            return BigDecimal.ZERO;
        }
        return jdbc.sql("SELECT COALESCE(SUM(cost_usd), 0) FROM llm_usage WHERE user_id = :userId")
                .param("userId", userId)
                .query(BigDecimal.class)
                .single();
    }

    @Transactional(readOnly = true)
    public BigDecimal budgetOf(Long userId) {
        if (userId == null) {
            return BigDecimal.ZERO;
        }
        return jdbc.sql("SELECT token_budget_usd FROM users WHERE id = :userId")
                .param("userId", userId)
                .query(BigDecimal.class)
                .optional()
                .orElse(BigDecimal.ZERO);
    }

    /**
     * @throws BudgetExceededException if the user has already spent their allowance
     */
    public void requireBudget(Long userId) {
        if (userId == null) {
            return;
        }
        BigDecimal spent = spentBy(userId);
        BigDecimal budget = budgetOf(userId);
        if (spent.compareTo(budget) >= 0) {
            throw new BudgetExceededException(spent, budget);
        }
    }

    /**
     * REQUIRES_NEW so the ledger row survives a rollback of whatever the call
     * was for. The money was spent regardless of whether the feature succeeded,
     * and a ledger that only records successes under-reports exactly when it
     * matters most.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BigDecimal record(Long userId, Long repositoryId, String feature, String model, TokenUsage usage) {
        BigDecimal cost = ModelPricing.costOf(model, usage);
        jdbc.sql("""
                        INSERT INTO llm_usage
                            (user_id, repository_id, feature, model,
                             input_tokens, output_tokens, cache_read_tokens, cache_write_tokens, cost_usd)
                        VALUES (:userId, :repoId, :feature, :model, :in, :out, :cacheRead, :cacheWrite, :cost)
                        """)
                .param("userId", userId)
                .param("repoId", repositoryId)
                .param("feature", feature)
                .param("model", model)
                .param("in", usage.inputTokens())
                .param("out", usage.outputTokens())
                .param("cacheRead", usage.cacheReadTokens())
                .param("cacheWrite", usage.cacheWriteTokens())
                .param("cost", cost)
                .update();

        log.info("{} on {}: in={} out={} cacheRead={} cacheWrite={} cost=${}",
                feature, model, usage.inputTokens(), usage.outputTokens(),
                usage.cacheReadTokens(), usage.cacheWriteTokens(), cost);
        return cost;
    }
}
