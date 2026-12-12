package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.RuleBasis;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * R4 类别归属错挂：类别码 ↔ 官方 9 位码前缀推导类别的一致性核对。
 *
 * <p>无 official_code 的条目一律 {@code not_applicable}，只计数、不进候选表，也不进错判分母；
 * 官方码格式不对标 {@code parse_error}；类别码未收录标 {@code unknown}。
 * 依据来自规则集 R4（《医疗保障基金结算清单填写规范》§1 医疗收费信息 98 项）。
 */
public final class R4CategoryRule {

  /** 规则号。 */
  public static final String RULE_ID = "R4";

  /** 依据（从规则集取）。 */
  public static final RuleBasis BASIS = RuleSet.builtin().get(RULE_ID).toBasis();

  /** 判定分支。 */
  public enum Status {
    /** 类别一致，不命中。 */
    MATCH,
    /** 类别错挂，命中。 */
    MISMATCH,
    /** 无官方码，不适用，不进候选表。 */
    NOT_APPLICABLE,
    /** 类别码不在 14 类映射表内。 */
    UNKNOWN_CATEGORY,
    /** 官方码解析失败。 */
    PARSE_ERROR
  }

  /** 一条判定明细。 */
  public static final class Detail {
    private final ChargeItem item;
    private final Status status;
    private final String categoryName;
    private final String derivedName;
    private final String message;

    Detail(ChargeItem item, Status status, String categoryName, String derivedName, String message) {
      this.item = item;
      this.status = status;
      this.categoryName = categoryName;
      this.derivedName = derivedName;
      this.message = message;
    }

    public ChargeItem item() { return item; }
    public Status status() { return status; }
    public String categoryName() { return categoryName; }
    public String derivedName() { return derivedName; }
    public String message() { return message; }
    public SourceRef source() { return item.source(); }

    @Override
    public String toString() { return item.code() + " " + status.name() + " " + message; }
  }

  /** 一次分析的结果。 */
  public static final class Analysis {
    private final List<Detail> details;
    private final Map<Status, Integer> counts;

    Analysis(List<Detail> details, Map<Status, Integer> counts) {
      this.details = Collections.unmodifiableList(new ArrayList<>(details));
      this.counts = Collections.unmodifiableMap(new HashMap<>(counts));
    }

    public List<Detail> details() { return details; }
    public int count(Status status) { return counts.getOrDefault(status, 0); }
    public int notApplicableCount() { return count(Status.NOT_APPLICABLE); }
    public int mismatchCount() { return count(Status.MISMATCH); }
    public int unknownCategoryCount() { return count(Status.UNKNOWN_CATEGORY); }
    public int parseErrorCount() { return count(Status.PARSE_ERROR); }

    /** @return 进入错判分母的条目数（不适用项已剔除） */
    public int applicableCount() {
      return details.size() - notApplicableCount();
    }
  }

  private R4CategoryRule() {}

  /** @param items 目录条目 @return 错挂 / 未知类别 / 解析失败的结论；not_applicable 不进表 */
  public static List<Finding> evaluate(List<ChargeItem> items) {
    List<Finding> findings = new ArrayList<>();
    for (Detail detail : analyze(items).details()) {
      if (detail.status() == Status.MATCH || detail.status() == Status.NOT_APPLICABLE) {
        continue;
      }
      findings.add(new Finding(detail.item().code(),
          detail.item().name() + "（" + detail.message() + "）",
          Verdict.UNKNOWN, BASIS, detail.source()));
    }
    return findings;
  }

  /** @param items 目录条目 @return 不适用（无官方码）条目数 */
  public static int countNotApplicable(List<ChargeItem> items) {
    return analyze(items).notApplicableCount();
  }

  /** @param items 目录条目 @return 逐条判定明细与各分支计数 */
  public static Analysis analyze(List<ChargeItem> items) {
    List<Detail> details = new ArrayList<>();
    for (ChargeItem item : items) {
      if (item.officialCode() == null || item.officialCode().trim().isEmpty()) {
        details.add(new Detail(item, Status.NOT_APPLICABLE, "", "",
            "无官方码，not_applicable，不进候选表"));
        continue;
      }
      OfficialCodeParser.ParsedCode parsed = OfficialCodeParser.parse(item.officialCode());
      if (parsed.parseError()) {
        details.add(new Detail(item, Status.PARSE_ERROR, "", "",
            "官方码解析失败：" + parsed.error()));
        continue;
      }
      CategoryMapper.CategoryEntry category = CategoryMapper.map(item.categoryCode());
      if (category.isUnknown()) {
        details.add(new Detail(item, Status.UNKNOWN_CATEGORY, "", parsed.derivedCategory().name(),
            "映射表未收录该类别：" + item.categoryCode()));
        continue;
      }
      CategoryMapper.CategoryEntry derived = parsed.derivedCategory();
      if (derived.isUnknown()) {
        details.add(new Detail(item, Status.UNKNOWN_CATEGORY, category.name(), "",
            "官方码前缀 " + parsed.categoryPrefix() + " 未收录于 14 类映射表"));
        continue;
      }
      if (category.name().equals(derived.name())) {
        details.add(new Detail(item, Status.MATCH, category.name(), derived.name(),
            "类别一致"));
      } else {
        details.add(new Detail(item, Status.MISMATCH, category.name(), derived.name(),
            "类别错挂：" + item.categoryCode() + "(" + category.name() + ")≠"
                + parsed.categoryPrefix() + "(" + derived.name() + ")"));
      }
    }
    Map<Status, Integer> counts = new HashMap<>();
    for (Detail detail : details) {
      counts.merge(detail.status(), 1, Integer::sum);
    }
    return new Analysis(details, counts);
  }
}
