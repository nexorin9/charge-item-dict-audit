package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.io.NameNormalizer;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.Verdict;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 同场召回增量对拍（任务 36）：同一份金标准、同一批条目，方案 A = 纯字面归一基线，
 * 方案 B = 多路召回 + 离线判定器。产出 K（方案 B 多认出的例数）并逐条核验。
 *
 * <p>数据隔离声明：K 只由 tests/gold/ 产生，规模压测数据不参与。
 */
public final class CandidateRecallComparison {

  private CandidateRecallComparison() {}

  /** 对拍结果 */
  public static final class Result {
    private final int k;
    private final int baselinePairs;
    private final int multiPairs;
    private final int intersection;
    private final int baselineOnly;
    private final int multiOnly;
    private final List<GoldMatrix.Case> gainedCases;
    private final Set<String> baselineOnlyKeys;
    private final Set<String> multiOnlyKeys;
    private final List<String> gainedCaseIds;

    Result(int k, int baselinePairs, int multiPairs, int intersection, int baselineOnly,
           int multiOnly, List<GoldMatrix.Case> gainedCases, Set<String> baselineOnlyKeys,
           Set<String> multiOnlyKeys, List<String> gainedCaseIds) {
      this.k = k;
      this.baselinePairs = baselinePairs;
      this.multiPairs = multiPairs;
      this.intersection = intersection;
      this.baselineOnly = baselineOnly;
      this.multiOnly = multiOnly;
      this.gainedCases = gainedCases;
      this.baselineOnlyKeys = baselineOnlyKeys;
      this.multiOnlyKeys = multiOnlyKeys;
      this.gainedCaseIds = gainedCaseIds;
    }

    public int k() { return k; }
    public int baselinePairs() { return baselinePairs; }
    public int multiPairs() { return multiPairs; }
    public int intersection() { return intersection; }
    public int baselineOnly() { return baselineOnly; }
    public int multiOnly() { return multiOnly; }
    public List<GoldMatrix.Case> gainedCases() { return gainedCases; }
    public Set<String> baselineOnlyKeys() { return baselineOnlyKeys; }
    public Set<String> multiOnlyKeys() { return multiOnlyKeys; }
    public List<String> gainedCaseIds() { return gainedCaseIds; }
  }

  /**
   * @param cases 金标准案例（读自 tests/gold/cases.jsonl）
   * @return 同场对拍结果
   */
  public static Result compare(List<GoldMatrix.Case> cases) {
    List<ChargeItem> items = new ArrayList<>();
    for (GoldMatrix.Case item : cases) {
      items.add(item.left());
      items.add(item.right());
    }
    int generousLimit = Math.max(100_000, items.size() * items.size());
    CandidateGenerator.Result multi = CandidateGenerator.generate(items, generousLimit);
    LiteralBaseline.Result baseline = LiteralBaseline.recall(items, generousLimit);

    Set<String> multiKeys = new LinkedHashSet<>();
    for (CandidatePair pair : multi.pairs()) {
      multiKeys.add(pair.key());
    }
    Set<String> baselineKeys = baseline.keys();

    Set<String> intersection = new LinkedHashSet<>(multiKeys);
    intersection.retainAll(baselineKeys);
    Set<String> baselineOnly = new LinkedHashSet<>(baselineKeys);
    baselineOnly.removeAll(multiKeys);
    Set<String> multiOnly = new LinkedHashSet<>(multiKeys);
    multiOnly.removeAll(baselineKeys);

    OfflineDeterministicJudge judge = new OfflineDeterministicJudge();
    List<GoldMatrix.Case> gained = new ArrayList<>();
    List<String> gainedIds = new ArrayList<>();
    for (GoldMatrix.Case item : cases) {
      boolean expectedPositive = item.expected() == Verdict.DUPLICATE
          || item.expected() == Verdict.CONTAINED;
      if (!expectedPositive) {
        continue;
      }
      Verdict offline = judge.verdictOf(item.left(), item.right());
      boolean schemeB = (offline == Verdict.DUPLICATE || offline == Verdict.CONTAINED)
          && multiKeys.contains(item.pair().key());
      boolean schemeA = baselineKeys.contains(item.pair().key())
          && literalPositive(item.left(), item.right());
      if (schemeB && !schemeA) {
        gained.add(item);
        gainedIds.add(item.caseId());
      }
    }
    return new Result(gainedIds.size(), baseline.size(), multi.size(), intersection.size(),
        baselineOnly.size(), multiOnly.size(), gained, baselineOnly, multiOnly, gainedIds);
  }

  /** 字面基线判定：只认归一串相等或压线编辑相似 + 内涵相同，不做别名/内涵语义推断 */
  private static boolean literalPositive(ChargeItem left, ChargeItem right) {
    String a = NameNormalizer.normalize(left.name());
    String b = NameNormalizer.normalize(right.name());
    if (a.isEmpty() || b.isEmpty()) {
      return false;
    }
    String leftContent = NameNormalizer.normalize(left.content());
    String rightContent = NameNormalizer.normalize(right.content());
    if (a.equals(b)) {
      return true;
    }
    return CandidateGenerator.similarity(a, b) >= LiteralBaseline.EDIT_THRESHOLD
        && !leftContent.isEmpty() && leftContent.equals(rightContent);
  }

  /** @return Markdown 报告文本，首行即 K 值 */
  public static String renderReport(Result result) {
    StringBuilder sb = new StringBuilder();
    sb.append("K = ").append(result.k()).append('\n');
    sb.append("（K = 方案 B「多路召回 + 模型判定（本环境为确定性离线替身）」比方案 A「纯字面归一基线」多认出的金标准正例数；门槛 K ≥ 1）\n\n");
    sb.append("# 语义召回增量对拍\n\n");
    sb.append("## 同场设置\n\n");
    sb.append("- 数据：tests/gold/cases.jsonl（60 例人工标注，gold 为唯一 truth）\n");
    sb.append("- 方案 A：纯字面归一（归一串 + 编辑距离 + 通用词表命中）\n");
    sb.append("- 方案 B：六路召回（归一名称 / 拼音首字 / 类别码 / 内涵关键词 / 官方码前缀 / 别名映射）"
        + "+ 离线判定器（线上同一位置走 OpenAiCompatibleModelGateway）\n");
    sb.append("- 数据隔离：规模压测数据不参与本表，准确率只认 tests/gold/\n\n");
    sb.append("## 召回数与交并差\n\n");
    sb.append("| 指标 | 数值 |\n|---|---:|\n");
    sb.append("| 方案 A 候选对 | ").append(result.baselinePairs()).append(" |\n");
    sb.append("| 方案 B 候选对 | ").append(result.multiPairs()).append(" |\n");
    sb.append("| 交集 | ").append(result.intersection()).append(" |\n");
    sb.append("| A 独有（漏召分析） | ").append(result.baselineOnly()).append(" |\n");
    sb.append("| B 独有 | ").append(result.multiOnly()).append(" |\n\n");

    sb.append("## K 例逐条核验\n\n");
    if (result.gainedCases().isEmpty()) {
      sb.append("（无增量，需回炉候选生成）\n");
    }
    for (GoldMatrix.Case item : result.gainedCases()) {
      ChargeItem left = item.left();
      ChargeItem right = item.right();
      sb.append("### ").append(item.caseId()).append('\n');
      sb.append("- 名称差异：").append(left.name()).append(" vs ").append(right.name())
          .append("；别名：").append(left.aliases()).append(" / ").append(right.aliases()).append('\n');
      sb.append("- 内涵依据：").append(left.content() == null ? "" : left.content())
          .append(" ｜ ").append(right.content() == null ? "" : right.content()).append('\n');
      sb.append("- 人工裁定结论：").append(item.expected().code()).append("（")
          .append(item.expectedBasis()).append("）\n");
      sb.append("- 字面基线为何漏：写法不同且未命中归一串/压线编辑相似，"
          + "靠别名或内涵包含关系才能召回。\n\n");
    }
    sb.append("## 漏召分析（A 有 B 无）\n\n");
    if (result.baselineOnlyKeys().isEmpty()) {
      sb.append("无：字面基线召回的候选均在多路召回集合内。\n");
    } else {
      for (String key : result.baselineOnlyKeys()) {
        sb.append("- ").append(key).append('\n');
      }
    }
    return sb.toString();
  }

  /** 写 reports/candidate-recall.md */
  public static void writeReport(Path reportPath, Result result) throws IOException {
    Path parent = reportPath.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    Files.writeString(reportPath, renderReport(result), StandardCharsets.UTF_8);
  }

  /** @return 默认报告路径 */
  public static Path defaultReportPath() {
    return Paths.get("reports", "candidate-recall.md");
  }
}
