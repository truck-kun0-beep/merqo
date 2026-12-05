package com.merqo.finance.domain.policy;

import java.util.List;

/**
 * Strategy contract for one Action Center insight detector.
 *
 * <p>Responsibility: inspect the caller's scoped {@link InsightContext} and emit relevant {@link
 * Insight} items without mutating state.
 *
 * <p>OOP concept: <b>Strategy &amp; Open/Closed Principle</b> — Spring discovers all {@code
 * InsightRule} beans as a list so new rules plug in without modifying the coordinator service.
 */
public interface InsightRule {

    /**
     * Rule category handled by this strategy.
     *
     * @return insight type
     */
    InsightType type();

    /**
     * Evaluates this rule for the caller's visible scope and period.
     *
     * @param context scoped rule evaluation context
     * @return matching insights (never {@code null})
     */
    List<Insight> evaluate(InsightContext context);
}
