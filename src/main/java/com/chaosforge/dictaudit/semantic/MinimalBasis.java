package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 最小依据集合（任务 34）：把一条语义结论改写为「有序、可下钻」的最小事实集。
 *
 * <p>事实顺序固定：两条候选原文行（文件名 + 行号 + 原文片段）→ 内涵 → 类别码 → 状态 → 依据条款。
 * Markdown 与结构化 JSON 由同一份 {@link #facts()} 渲染，内容天然一致。
 * 取不到两条原文行即 {@code no_basis}，该结论不得进入候选表。
 */
public final class MinimalBasis {

  private final String code;
  private final String targetCode;
  private final String verdict;
  private final String basisClause;
  private final boolean expandable;
  private final List<Fact> facts;

  private MinimalBasis(String code, String targetCode, String verdict, String basisClause,
                       boolean expandable, List<Fact> facts) {
    this.code = code;
    this.targetCode = targetCode;
    this.verdict = verdict;
    this.basisClause = basisClause;
    this.expandable = expandable;
    this.facts = Collections.unmodifiableList(new ArrayList<>(facts));
  }

  /** 一条可下钻事实 */
  public static final class Fact {
    private final String label;
    private final String file;
    private final int row;
    private final String text;

    public Fact(String label, String file, int row, String text) {
      this.label = label;
      this.file = file == null ? "" : file;
      this.row = row;
      this.text = text == null ? "" : text;
    }

    public String label() { return label; }
    public String file() { return file; }
    public int row() { return row; }
    public String text() { return text; }

    /** @return 人读值：文件名:行号 — 原文片段 */
    public String value() {
      return row > 0 ? file + ":" + row + " — " + text : text;
    }

    /** @return 结构化 JSON 片段 */
    public String toJson() {
      return "{\"label\":" + JsonKit.quote(label) + ",\"file\":" + JsonKit.quote(file)
          + ",\"row\":" + row + ",\"text\":" + JsonKit.quote(text) + "}";
    }
  }

  /** @return 用内置规则集构建最小依据 */
  public static MinimalBasis of(CandidatePair pair, Judgement judgement) {
    return of(pair, judgement, RuleSet.builtin());
  }

  /** @return 用指定规则集构建；依据条款优先取结论里的，其次取规则定义的 */
  public static MinimalBasis of(CandidatePair pair, Judgement judgement, RuleSet ruleSet) {
    String clause = judgement.basisClause() == null || judgement.basisClause().isEmpty()
        ? "" : judgement.basisClause();
    if (clause.isEmpty() && ruleSet != null && ruleSet.get("R5") != null) {
      clause = ruleSet.get("R5").basisRef();
    }
    List<Fact> facts = new ArrayList<>();
    boolean expandable = hasSource(pair.left()) && hasSource(pair.right());
    facts.add(lineFact("左项原文行", pair.left()));
    facts.add(lineFact("右项原文行", pair.right()));
    facts.add(new Fact("左项内涵", "", 0, text(pair.left().content())));
    facts.add(new Fact("右项内涵", "", 0, text(pair.right().content())));
    facts.add(new Fact("类别码", "", 0,
        text(pair.left().categoryCode()) + " / " + text(pair.right().categoryCode())));
    facts.add(new Fact("状态", "", 0, status(pair.left()) + " / " + status(pair.right())));
    facts.add(new Fact("依据条款", "", 0, clause));
    return new MinimalBasis(pair.left().code(), pair.right().code(),
        judgement.verdict() == null ? "" : judgement.verdict().code(), clause,
        expandable, facts);
  }

  private static Fact lineFact(String label, ChargeItem item) {
    SourceRef source = item.source();
    if (source == null) {
      return new Fact(label, "", 0, "无原文行");
    }
    String snippet = item.rawName() == null ? item.name() : item.rawName();
    return new Fact(label, source.sourceFile(), source.sourceRow(), snippet);
  }

  private static boolean hasSource(ChargeItem item) {
    SourceRef source = item.source();
    return source != null && !source.sourceFile().isEmpty() && source.sourceRow() >= 1;
  }

  private static String text(String value) {
    return value == null || value.isEmpty() ? "（空）" : value;
  }

  private static String status(ChargeItem item) {
    return item.status() == null ? "未知" : item.status().label();
  }

  public String code() { return code; }
  public String targetCode() { return targetCode; }
  public String verdict() { return verdict; }
  public String basisClause() { return basisClause; }
  public boolean expandable() { return expandable; }
  public List<Fact> facts() { return facts; }

  /** @return 贴进邮件用的 Markdown 片段 */
  public String renderMarkdown() {
    StringBuilder sb = new StringBuilder();
    sb.append("## 最小依据集合：").append(code).append(" / ").append(targetCode).append('\n');
    sb.append("判定：").append(verdict).append("；可下钻：")
        .append(expandable ? "是" : "否（no_basis）").append('\n');
    for (int i = 0; i < facts.size(); i++) {
      Fact fact = facts.get(i);
      sb.append(i + 1).append(". ").append(fact.label()).append("：").append(fact.value())
          .append('\n');
    }
    return sb.toString();
  }

  /** @return 供界面抽屉使用的结构化 JSON（与 Markdown 同源同序） */
  public String toJson() {
    StringBuilder sb = new StringBuilder("{");
    sb.append("\"code\":").append(JsonKit.quote(code)).append(',');
    sb.append("\"target_code\":").append(JsonKit.quote(targetCode)).append(',');
    sb.append("\"verdict\":").append(JsonKit.quote(verdict)).append(',');
    sb.append("\"basis_clause\":").append(JsonKit.quote(basisClause)).append(',');
    sb.append("\"expandable\":").append(expandable).append(',');
    sb.append("\"facts\":[");
    for (int i = 0; i < facts.size(); i++) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(facts.get(i).toJson());
    }
    return sb.append("]}").toString();
  }
}
