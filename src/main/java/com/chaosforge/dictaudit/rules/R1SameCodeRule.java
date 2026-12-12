package com.chaosforge.dictaudit.rules;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.Verdict;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * R1 同码重复检测：同一项目编码在目录中出现多条 → 该编码下的全部行都命中。
 *
 * <p>判定算子：{@code groupBy(code).count > 1}（spec.md §3 R1）。
 *
 * <p>依据：
 *
 * <ul>
 *   <li>《医疗保障基金使用监督管理条例》（国务院令第735号）第三十八条第（三）项：「（三）重复收费、超标准收费、分解项目收费；」
 *   <li>{@code domain/rules/医保违规负面清单.md} §3.3：「重复收费：已收取某诊疗项目费用，再单独收取该项目内涵或步骤已包含的相关项目费用。」
 * </ul>
 *
 * <p>本规则是纯确定性的：不经过模型，同输入两次运行结果一致。
 */
public final class R1SameCodeRule {

  /** 规则号。 */
  public static final String RULE_ID = "R1";

  /** 判定依据（文件 + 文号 + 条款 + 原文摘录）。 */
  public static final RuleBasis BASIS =
      new RuleBasis(
          RULE_ID,
          "《医疗保障基金使用监督管理条例》（国务院令第735号）第三十八条第（三）项；"
              + "domain/rules/医保违规负面清单.md §3.3 重复收费",
          "（三）重复收费、超标准收费、分解项目收费；"
              + "重复收费：已收取某诊疗项目费用，再单独收取该项目内涵或步骤已包含的相关项目费用。");

  private R1SameCodeRule() {}

  /**
   * @param items 目录条目（顺序即导出顺序）
   * @return 命中的结论，顺序与输入一致（同码组内按原始行序）
   */
  public static List<Finding> evaluate(List<ChargeItem> items) {
    Map<String, List<ChargeItem>> byCode = new LinkedHashMap<>();
    for (ChargeItem item : items) {
      byCode.computeIfAbsent(item.code(), key -> new ArrayList<>()).add(item);
    }

    List<Finding> findings = new ArrayList<>();
    for (Map.Entry<String, List<ChargeItem>> entry : byCode.entrySet()) {
      List<ChargeItem> group = entry.getValue();
      if (group.size() <= 1) {
        continue;
      }
      for (ChargeItem item : group) {
        findings.add(
            new Finding(item.code(), item.name(), Verdict.DUPLICATE, BASIS, item.source()));
      }
    }
    return findings;
  }

  /**
   * @param items 目录条目
   * @return 同码组数（组内条目数 &gt; 1 的组）
   */
  public static int countDuplicateGroups(List<ChargeItem> items) {
    Map<String, Integer> counter = new LinkedHashMap<>();
    for (ChargeItem item : items) {
      counter.merge(item.code(), 1, Integer::sum);
    }
    int groups = 0;
    for (Integer count : counter.values()) {
      if (count > 1) {
        groups++;
      }
    }
    return groups;
  }
}
