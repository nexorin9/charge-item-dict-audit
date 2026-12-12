package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.io.NameNormalizer;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * R6 分解收费派生（任务 35）：只从 {@code contained} 结论派生，不新增判定路径。
 *
 * <p>「含 / 包括」驱动 decomposable_risk；「不含 X」反向豁免标 excluded_by_clause；
 * 父项含多个可收费子项时逐条派生，同一父子关系不重复计数。
 * 每条派生同时挂 R1/R6 依据与国务院令第735号第三十八条第（三）项，并带两侧源行号。
 */
public final class R6Derivation {

  public static final String RISK = "decomposable_risk";
  public static final String EXCLUDED = "excluded_by_clause";

  private static final Pattern TRIGGER = Pattern.compile("不含|包括|含");
  private static final String NEGATIVE_CLAUSE = "国务院令第735号 第三十八条第（三）项";

  private final RuleSet ruleSet;

  public R6Derivation() {
    this(RuleSet.builtin());
  }

  public R6Derivation(RuleSet ruleSet) {
    this.ruleSet = ruleSet;
  }

  /** 一条派生结论 */
  public static final class Derivation {
    private final String parentCode;
    private final String childCode;
    private final String triggerWord;
    private final String kind;
    private final String basisClause;
    private final List<String> basisRefs;
    private final String basisText;
    private final SourceRef parentSource;
    private final SourceRef childSource;
    private final String ruleVersion;

    Derivation(String parentCode, String childCode, String triggerWord, String kind,
               String basisClause, List<String> basisRefs, String basisText,
               SourceRef parentSource, SourceRef childSource, String ruleVersion) {
      this.parentCode = parentCode;
      this.childCode = childCode;
      this.triggerWord = triggerWord;
      this.kind = kind;
      this.basisClause = basisClause;
      this.basisRefs = basisRefs;
      this.basisText = basisText;
      this.parentSource = parentSource;
      this.childSource = childSource;
      this.ruleVersion = ruleVersion;
    }

    public String parentCode() { return parentCode; }
    public String childCode() { return childCode; }
    public String triggerWord() { return triggerWord; }
    public String kind() { return kind; }
    public String basisClause() { return basisClause; }
    public List<String> basisRefs() { return basisRefs; }
    public String basisText() { return basisText; }
    public SourceRef parentSource() { return parentSource; }
    public SourceRef childSource() { return childSource; }
    public String ruleVersion() { return ruleVersion; }

    /** @return 结构化 JSON（两侧源行号与依据条款齐备） */
    public String toJson() {
      StringBuilder sb = new StringBuilder("{");
      sb.append("\"parent_code\":").append(JsonKit.quote(parentCode)).append(',');
      sb.append("\"child_code\":").append(JsonKit.quote(childCode)).append(',');
      sb.append("\"trigger_word\":").append(JsonKit.quote(triggerWord)).append(',');
      sb.append("\"kind\":").append(JsonKit.quote(kind)).append(',');
      sb.append("\"basis_clause\":").append(JsonKit.quote(basisClause)).append(',');
      sb.append("\"basis_refs\":").append(JsonKit.stringArray(basisRefs)).append(',');
      sb.append("\"basis_text\":").append(JsonKit.quote(basisText)).append(',');
      sb.append("\"parent_source\":").append(JsonKit.quote(String.valueOf(parentSource))).append(',');
      sb.append("\"child_source\":").append(JsonKit.quote(String.valueOf(childSource))).append(',');
      sb.append("\"rule_version\":").append(JsonKit.quote(ruleVersion));
      return sb.append('}').toString();
    }
  }

  /** 派生结果 + 对账计数 */
  public static final class Result {
    private final List<Derivation> derivations;
    private final int containedCount;
    private final int excludedCount;
    private final int skippedNotChargeable;

    Result(List<Derivation> derivations, int containedCount, int excludedCount,
           int skippedNotChargeable) {
      this.derivations = Collections.unmodifiableList(new ArrayList<>(derivations));
      this.containedCount = containedCount;
      this.excludedCount = excludedCount;
      this.skippedNotChargeable = skippedNotChargeable;
    }

    public List<Derivation> derivations() { return derivations; }
    public int containedCount() { return containedCount; }
    public int excludedCount() { return excludedCount; }
    public int skippedNotChargeable() { return skippedNotChargeable; }
    public int riskCount() {
      int count = 0;
      for (Derivation derivation : derivations) {
        if (RISK.equals(derivation.kind())) {
          count++;
        }
      }
      return count;
    }
  }

  /**
   * @param pairs 候选对（与 judgements 顺序一致或按 code 对匹配）
   * @param judgements 语义结论
   * @return 派生结果
   */
  public Result derive(List<CandidatePair> pairs, List<Judgement> judgements) {
    Map<String, Judgement> byKey = new LinkedHashMap<>();
    for (Judgement judgement : judgements) {
      byKey.put(judgement.code() + "|" + judgement.targetCode(), judgement);
    }
    List<Derivation> derivations = new ArrayList<>();
    Set<String> seen = new LinkedHashSet<>();
    int containedCount = 0;
    int excludedCount = 0;
    int skipped = 0;
    for (CandidatePair pair : pairs) {
      Judgement judgement = byKey.get(pair.left().code() + "|" + pair.right().code());
      if (judgement == null || judgement.verdict() != Verdict.CONTAINED) {
        continue;
      }
      containedCount++;
      ChargeItem[] roles = roles(pair);
      ChargeItem parent = roles[0];
      ChargeItem child = roles[1];
      for (Trigger trigger : triggers(NameNormalizer.normalize(parent.content()))) {
        if (!matches(trigger.word(), child)) {
          continue;
        }
        String identity = parent.code() + "->" + child.code() + "|" + trigger.word()
            + "|" + trigger.kind();
        if (!seen.add(identity)) {
          continue;
        }
        if (EXCLUDED.equals(trigger.kind())) {
          excludedCount++;
          derivations.add(build(parent, child, trigger, EXCLUDED));
        } else if (separatelyChargeable(child)) {
          derivations.add(build(parent, child, trigger, RISK));
        } else {
          skipped++;
        }
      }
    }
    return new Result(derivations, containedCount, excludedCount, skipped);
  }

  /** 判定谁是大项：内涵包含对方名称/内涵的一方为父项 */
  private static ChargeItem[] roles(CandidatePair pair) {
    String leftContent = NameNormalizer.normalize(pair.left().content());
    String rightContent = NameNormalizer.normalize(pair.right().content());
    String leftName = NameNormalizer.normalize(pair.left().name());
    String rightName = NameNormalizer.normalize(pair.right().name());
    boolean leftIsParent = (!rightName.isEmpty() && leftContent.contains(rightName))
        || (!rightContent.isEmpty() && leftContent.contains(rightContent))
        || OfflineDeterministicJudge.excluded(pair.left(), pair.right());
    return leftIsParent
        ? new ChargeItem[] {pair.left(), pair.right()}
        : new ChargeItem[] {pair.right(), pair.left()};
  }

  private Derivation build(ChargeItem parent, ChargeItem child, Trigger trigger, String kind) {
    String clause = ruleSet.get("R1") == null ? "" : ruleSet.get("R1").basisRef();
    String text = ruleSet.get("R6") == null ? "" : ruleSet.get("R6").basisText();
    List<String> refs = new ArrayList<>();
    refs.add(clause);
    if (ruleSet.get("R5") != null) {
      refs.add(ruleSet.get("R5").basisRef());
    }
    refs.add(NEGATIVE_CLAUSE);
    return new Derivation(parent.code(), child.code(), trigger.word(), kind,
        clause, refs, text, parent.source(), child.source(), ruleSet.version());
  }

  /** @return 子项是否可单独计价；明确写「不单独计价/不可另收费」时返回 false */
  static boolean separatelyChargeable(ChargeItem child) {
    String content = NameNormalizer.normalize(child.content());
    for (String marker : List.of("不单独计价", "不可单独收费", "不得单独收费", "不另收费",
        "不另行收费", "不单独收费")) {
      if (content.contains(marker)) {
        return false;
      }
    }
    return true;
  }

  /** @return 触发词：从「不含 X / 包括 X / 含 X」中切出 X */
  static List<Trigger> triggers(String content) {
    List<Trigger> result = new ArrayList<>();
    if (content == null || content.isEmpty()) {
      return result;
    }
    Matcher matcher = TRIGGER.matcher(content);
    while (matcher.find()) {
      int start = matcher.end();
      int end = content.length();
      Matcher next = TRIGGER.matcher(content);
      if (next.find(start)) {
        end = next.start();
      }
      String word = content.substring(start, end);
      word = word.replaceAll("^[，,、；;：:及和与\\s]+", "")
          .replaceAll("[，,、；;：:及和与\\s]+$", "");
      if (word.length() >= 2) {
        result.add(new Trigger(matcher.group(), word));
      }
    }
    return result;
  }

  /** 触发词与方向（含 / 包括 / 不含） */
  static final class Trigger {
    private final String kind;
    private final String word;

    Trigger(String marker, String word) {
      this.kind = "不含".equals(marker) ? EXCLUDED : RISK;
      this.word = word;
    }

    String kind() { return kind; }
    String word() { return word; }
  }

  private static boolean matches(String word, ChargeItem child) {
    String name = NameNormalizer.normalize(child.name());
    String content = NameNormalizer.normalize(child.content());
    return (!name.isEmpty() && (word.contains(name) || name.contains(word)))
        || (!content.isEmpty() && word.contains(content));
  }
}
