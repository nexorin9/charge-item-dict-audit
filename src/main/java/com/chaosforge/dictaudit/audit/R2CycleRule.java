package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.RuleBasis;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.util.ArrayList;
import java.util.List;

/**
 * R2 层级成环：Tarjan 找出的每个环上节点各出一条结论，带原文行号。
 *
 * <p>判定算子与依据均来自 {@link RuleSet#builtin()} 的 R2 定义，不在规则类里另写一份依据。
 */
public final class R2CycleRule {

  /** 规则号。 */
  public static final String RULE_ID = "R2";

  /** 依据（从规则集取，避免两处依据漂移）。 */
  public static final RuleBasis BASIS = RuleSet.builtin().get(RULE_ID).toBasis();

  private R2CycleRule() {}

  /** @param items 目录条目 @return 环上每个节点一条结论 */
  public static List<Finding> evaluate(List<ChargeItem> items) {
    List<Finding> findings = new ArrayList<>();
    for (CycleDetector.Cycle cycle : analyze(items).cycles()) {
      for (ChargeItem node : cycle.nodes()) {
        findings.add(new Finding(node.code(), node.name() + "（层级成环）",
            Verdict.DUPLICATE, BASIS, node.source()));
      }
    }
    return findings;
  }

  /** @param items 目录条目 @return 完整环分析（环路径 + 节点 + 源行号 + 告警） */
  public static CycleDetector.Analysis analyze(List<ChargeItem> items) {
    return CycleDetector.analyze(items);
  }
}
