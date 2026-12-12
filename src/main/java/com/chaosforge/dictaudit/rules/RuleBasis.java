package com.chaosforge.dictaudit.rules;

import java.util.Objects;

/**
 * 判定依据：一条结论凭什么这么判。
 *
 * <p>每个依据都必须能指回一份具体文件的一个具体条款，并附原文摘录——
 * 医保办抽查时靠这个当场答话。没有依据的规则一律标「经验推断」，不与有官方依据的规则混列。
 */
public final class RuleBasis {

  private final String ruleId;
  private final String basisClause;
  private final String basisText;
  private final boolean empirical;

  /**
   * @param ruleId 规则号，如 R1
   * @param basisClause 依据定位（文件路径 + 文号 + 条款）
   * @param basisText 依据原文摘录
   */
  public RuleBasis(String ruleId, String basisClause, String basisText) {
    this(ruleId, basisClause, basisText, false);
  }

  /**
   * @param ruleId 规则号
   * @param basisClause 依据定位
   * @param basisText 依据原文摘录
   * @param empirical true 表示「经验推断」——院内无官方依据，需人工确认
   */
  public RuleBasis(String ruleId, String basisClause, String basisText, boolean empirical) {
    this.ruleId = Objects.requireNonNull(ruleId, "ruleId 不能为空");
    this.basisClause = Objects.requireNonNull(basisClause, "basisClause 不能为空");
    this.basisText = Objects.requireNonNull(basisText, "basisText 不能为空");
    this.empirical = empirical;
  }

  /** @return 规则号 */
  public String ruleId() {
    return ruleId;
  }

  /** @return 依据定位（文件 + 文号 + 条款） */
  public String basisClause() {
    return basisClause;
  }

  /** @return 依据原文摘录 */
  public String basisText() {
    return basisText;
  }

  /** @return 是否为「经验推断」规则 */
  public boolean isEmpirical() {
    return empirical;
  }
}
