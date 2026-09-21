package com.projectanalyser.llm;

import com.projectanalyser.common.error.ApplicationException;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;

/**
 * 402 rather than 429: the request is well formed and the user is not sending
 * too many of them - they have simply run out of allowance, and no amount of
 * waiting changes that.
 */
public class BudgetExceededException extends ApplicationException {

    public BudgetExceededException(BigDecimal spent, BigDecimal budget) {
        super(HttpStatus.PAYMENT_REQUIRED,
                "Model budget exhausted: $%s of $%s used. Raise token_budget_usd for this user to continue."
                        .formatted(spent.setScale(4, java.math.RoundingMode.HALF_UP), budget));
    }
}
