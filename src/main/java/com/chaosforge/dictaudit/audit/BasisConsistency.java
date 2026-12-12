package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.RuleBasis;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.util.ArrayList;
import java.util.List;

/**
 * 依据一致性核对：每条结论都能在规则集里查到规则号与依据条款原文。
 *
 * <p>查不到的结论不落候选表：{@link #invalid} 给出拦截清单，
 * {@link #requireValid} 直接抛中文错误并点名结论 id。
 */
public final class BasisConsistency {

  private BasisConsistency() {}

  /**
   * @param findings 结论
   * @param ruleSet 规则集
   * @return 依据缺失 / 规则号不存在的结论（应被拦下）
   */
  public static List<Finding> invalid(List<Finding> findings, RuleSet ruleSet) {
    List<Finding> invalid = new ArrayList<>();
    for (Finding finding : findings) {
      if (isInvalid(finding, ruleSet)) {
        invalid.add(finding);
      }
    }
    return invalid;
  }

  /**
   * @param findings 结论
   * @param ruleSet 规则集
   * @return 依据齐备的结论
   */
  public static List<Finding> valid(List<Finding> findings, RuleSet ruleSet) {
    List<Finding> valid = new ArrayList<>();
    for (Finding finding : findings) {
      if (!isInvalid(finding, ruleSet)) {
        valid.add(finding);
      }
    }
    return valid;
  }

  /** @return 依据缺失数 */
  public static int missingCount(List<Finding> findings, RuleSet ruleSet) {
    return invalid(findings, ruleSet).size();
  }

  /**
   * @param findings 结论
   * @param ruleSet 规则集
   * @throws IllegalStateException 存在无依据结论时抛错，列出被拦下的 code|ruleId
   */
  public static void requireValid(List<Finding> findings, RuleSet ruleSet) {
    List<Finding> invalid = invalid(findings, ruleSet);
    if (invalid.isEmpty()) {
      return;
    }
    List<String> ids = new ArrayList<>();
    for (Finding finding : invalid) {
      ids.add(finding.code() + "|" + finding.basis().ruleId());
    }
    throw new IllegalStateException(
        "结论依据缺失，已拦下 " + invalid.size() + " 条：" + String.join("；", ids));
  }

  /** @return 规则集里是否所有规则都有依据（经验推断项须显式标注） */
  public static boolean ruleSetHasBasis(RuleSet ruleSet) {
    if (!ruleSet.staticErrors().isEmpty()) {
      return false;
    }
    for (com.chaosforge.dictaudit.rules.RuleDefinition definition : ruleSet.rules().values()) {
      RuleBasis basis = definition.toBasis();
      if (basis.basisClause().isEmpty() || (!definition.empirical() && basis.basisText().isEmpty())) {
        return false;
      }
    }
    return true;
  }

  private static boolean isInvalid(Finding finding, RuleSet ruleSet) {
    RuleBasis basis = finding.basis();
    if (basis == null) {
      return true;
    }
    if (ruleSet.get(basis.ruleId()) == null) {
      return true;
    }
    return basis.basisClause().isEmpty() || basis.basisText().isEmpty();
  }
}
