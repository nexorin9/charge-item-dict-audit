package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.RuleBasis;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * R7 多重挂接：同一 code 出现多个不同的 parent_code → 命中并标「经验推断 · 待确认」。
 *
 * <p>院内口径未见官方文件，规则集里 R7 的 empirical=true；这类结论单独计数，
 * 不与有官方依据的 R1–R4 混列。
 */
public final class R7MultiParentRule {

  /** 规则号。 */
  public static final String RULE_ID = "R7";

  /** 依据（经验推断，从规则集取）。 */
  public static final RuleBasis BASIS = RuleSet.builtin().get(RULE_ID).toBasis();

  /** 一条多重挂接明细。 */
  public static final class Detail {
    private final String code;
    private final List<String> parents;
    private final List<SourceRef> sources;

    Detail(String code, List<String> parents, List<SourceRef> sources) {
      this.code = code;
      this.parents = Collections.unmodifiableList(new ArrayList<>(parents));
      this.sources = Collections.unmodifiableList(new ArrayList<>(sources));
    }

    public String code() { return code; }
    public List<String> parents() { return parents; }
    public List<SourceRef> sources() { return sources; }
  }

  private R7MultiParentRule() {}

  /**
   * @param items 目录条目
   * @return 每条多重挂接命中一条结论；结论依据标经验推断，结论名标待确认
   */
  public static List<Finding> evaluate(List<ChargeItem> items) {
    List<Finding> findings = new ArrayList<>();
    for (Detail detail : analyze(items)) {
      for (SourceRef source : detail.sources()) {
        findings.add(new Finding(detail.code(),
            detail.code() + "（多重挂接·经验推断·待确认：" + String.join("/", detail.parents()) + "）",
            Verdict.UNKNOWN, BASIS, source));
      }
    }
    return findings;
  }

  /** @param items 目录条目 @return 多重挂接明细（每个 code 一条） */
  public static List<Detail> analyze(List<ChargeItem> items) {
    Map<String, Set<String>> parentsByCode = new LinkedHashMap<>();
    Map<String, List<SourceRef>> sourcesByCode = new LinkedHashMap<>();
    for (ChargeItem item : items) {
      if (item.parentCode() == null) {
        continue;
      }
      parentsByCode.computeIfAbsent(item.code(), key -> new LinkedHashSet<>()).add(item.parentCode());
      sourcesByCode.computeIfAbsent(item.code(), key -> new ArrayList<>()).add(item.source());
    }
    List<Detail> details = new ArrayList<>();
    for (Map.Entry<String, Set<String>> entry : parentsByCode.entrySet()) {
      if (entry.getValue().size() > 1) {
        details.add(new Detail(entry.getKey(),
            new ArrayList<>(entry.getValue()), sourcesByCode.get(entry.getKey())));
      }
    }
    return details;
  }

  /** @param findings 结论 @return 经验推断结论条数（单独计数） */
  public static int countEmpirical(List<Finding> findings) {
    int count = 0;
    for (Finding finding : findings) {
      if (finding.basis().isEmpirical()) {
        count++;
      }
    }
    return count;
  }
}
