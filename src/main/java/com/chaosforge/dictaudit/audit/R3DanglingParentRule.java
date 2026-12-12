package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.RuleBasis;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * R3 悬空父级：挂停用 / 孤儿 / 跨源冲突 / 根节点歧义。
 *
 * <p>判定算子：{@code parent.status=disabled OR parent.missing}（规则集 R3）。
 * 挂到已停用父级、挂到不存在的父级各出一条结论，均带 source_file/source_row；
 * 同一 code 在两源给出不同父级时双记且不单方裁定；根节点父级为空属数据质量歧义，
 * 不进候选表，只计入数据质量行。
 */
public final class R3DanglingParentRule {

  /** 规则号。 */
  public static final String RULE_ID = "R3";

  /** 依据（从规则集取）。 */
  public static final RuleBasis BASIS = RuleSet.builtin().get(RULE_ID).toBasis();

  /** 四类细分。 */
  public enum Kind {
    /** 挂到已停用父级。 */
    DISABLED_PARENT("挂停用父级"),
    /** 挂到不存在的父级。 */
    ORPHAN("孤儿"),
    /** 跨源父级不一致，双记不裁定。 */
    CONFLICT("跨源父级冲突"),
    /** 根节点无父级，属数据质量歧义，不判定。 */
    AMBIGUOUS("根节点歧义");

    private final String label;

    Kind(String label) { this.label = label; }

    public String label() { return label; }
  }

  /** 一条细分结论。 */
  public static final class Detail {
    private final ChargeItem item;
    private final Kind kind;
    private final String parentCode;
    private final String message;

    Detail(ChargeItem item, Kind kind, String parentCode, String message) {
      this.item = item;
      this.kind = kind;
      this.parentCode = parentCode;
      this.message = message;
    }

    public ChargeItem item() { return item; }
    public Kind kind() { return kind; }
    public String parentCode() { return parentCode; }
    public String message() { return message; }
    public SourceRef source() { return item.source(); }

    @Override
    public String toString() { return item.code() + " " + kind.label() + " " + message; }
  }

  /** 一次分析的结果。 */
  public static final class Analysis {
    private final List<Detail> details;
    private final Map<Kind, Integer> counts;

    Analysis(List<Detail> details, Map<Kind, Integer> counts) {
      this.details = Collections.unmodifiableList(new ArrayList<>(details));
      this.counts = Collections.unmodifiableMap(new HashMap<>(counts));
    }

    public List<Detail> details() { return details; }
    public int count(Kind kind) { return counts.getOrDefault(kind, 0); }
    public int disabledParentCount() { return count(Kind.DISABLED_PARENT); }
    public int orphanCount() { return count(Kind.ORPHAN); }
    public int conflictCount() { return count(Kind.CONFLICT); }
    public int ambiguousCount() { return count(Kind.AMBIGUOUS); }
  }

  private R3DanglingParentRule() {}

  /** @param items 目录条目 @return 进候选表的结论（歧义项不出结论） */
  public static List<Finding> evaluate(List<ChargeItem> items) {
    List<Finding> findings = new ArrayList<>();
    for (Detail detail : analyze(items).details()) {
      if (detail.kind() == Kind.AMBIGUOUS) {
        continue;
      }
      findings.add(new Finding(detail.item().code(),
          detail.item().name() + "（" + detail.kind().label() + "）",
          Verdict.UNKNOWN, BASIS, detail.source()));
    }
    return findings;
  }

  /**
   * @param items 目录条目
   * @return 四类细分结论：挂停用 / 孤儿 / 跨源冲突双记 / 根节点歧义
   */
  public static Analysis analyze(List<ChargeItem> items) {
    Map<String, ChargeItem> byCode = new LinkedHashMap<>();
    for (ChargeItem item : items) {
      byCode.putIfAbsent(item.code(), item);
    }

    // 先找跨源父级冲突：同一 code 的不同条目给出不同 parent_code。
    Map<String, Set<String>> parentsByCode = new LinkedHashMap<>();
    for (ChargeItem item : items) {
      if (item.parentCode() == null) {
        continue;
      }
      parentsByCode.computeIfAbsent(item.code(), key -> new LinkedHashSet<>()).add(item.parentCode());
    }
    Set<String> conflictCodes = new HashSet<>();
    for (Map.Entry<String, Set<String>> entry : parentsByCode.entrySet()) {
      if (entry.getValue().size() > 1) {
        conflictCodes.add(entry.getKey());
      }
    }

    List<Detail> details = new ArrayList<>();
    for (ChargeItem item : items) {
      String parent = item.parentCode();
      if (parent == null) {
        details.add(new Detail(item, Kind.AMBIGUOUS, null,
            "根节点无父级，按数据质量歧义处理，不进候选表"));
        continue;
      }
      if (conflictCodes.contains(item.code())) {
        details.add(new Detail(item, Kind.CONFLICT, parent,
            "同名编码在两源给出不同上级，双记不裁定；冲突字段：parent_code"));
        continue;
      }
      ChargeItem parentItem = byCode.get(parent);
      if (parentItem == null) {
        details.add(new Detail(item, Kind.ORPHAN, parent,
            "上级编码 " + parent + " 不在目录内"));
      } else if (parentItem.status() == Status.DISABLED) {
        details.add(new Detail(item, Kind.DISABLED_PARENT, parent,
            "上级编码 " + parent + " 状态为停用"));
      }
    }

    Map<Kind, Integer> counts = new HashMap<>();
    for (Detail detail : details) {
      counts.merge(detail.kind(), 1, Integer::sum);
    }
    return new Analysis(details, counts);
  }
}
