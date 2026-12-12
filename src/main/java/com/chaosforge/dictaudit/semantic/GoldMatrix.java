package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
import com.chaosforge.dictaudit.model.Verdict;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 金标准对拍与混淆矩阵（任务 5/14）：读 tests/gold/cases.jsonl → 离线判定器 →
 * 混淆矩阵 + precision / recall / 拒判率 + 漏判/错判/该拒未拒三类 case_id。
 *
 * <p><b>口径声明</b>：本环境没有真实模型凭证，对拍使用 {@link OfflineDeterministicJudge}
 * 这一确定性离线替身；线上路径唯一出口是 {@link OpenAiCompatibleModelGateway}。
 * 替身不是伪造模型调用，报告里显式标注，避免把离线三数误读成线上模型指标。
 */
public final class GoldMatrix {

  public static final double PRECISION_GATE = 0.90;
  public static final double RECALL_GATE = 0.85;
  public static final double REFUSAL_GATE = 0.15;

  private GoldMatrix() {}

  /** 一条金标准案例 */
  public static final class Case {
    private final String caseId;
    private final ChargeItem left;
    private final ChargeItem right;
    private final Verdict expected;
    private final String expectedBasis;
    private final boolean negative;
    private final String annotator;
    private final String source;

    Case(String caseId, ChargeItem left, ChargeItem right, Verdict expected,
         String expectedBasis, boolean negative, String annotator, String source) {
      this.caseId = caseId;
      this.left = left;
      this.right = right;
      this.expected = expected;
      this.expectedBasis = expectedBasis;
      this.negative = negative;
      this.annotator = annotator;
      this.source = source;
    }

    public String caseId() { return caseId; }
    public ChargeItem left() { return left; }
    public ChargeItem right() { return right; }
    public Verdict expected() { return expected; }
    public String expectedBasis() { return expectedBasis; }
    public boolean negative() { return negative; }
    public String annotator() { return annotator; }
    public String source() { return source; }

    public CandidatePair pair() {
      return new CandidatePair(left, right, CandidatePair.channels("gold_case"), 1.0);
    }
  }

  /** 逐例结果 */
  public static final class Row {
    private final String caseId;
    private final Verdict expected;
    private final Verdict predicted;
    private final String refusalReason;
    private final String basisClause;

    Row(String caseId, Verdict expected, Verdict predicted,
        String refusalReason, String basisClause) {
      this.caseId = caseId;
      this.expected = expected;
      this.predicted = predicted;
      this.refusalReason = refusalReason;
      this.basisClause = basisClause;
    }

    public String caseId() { return caseId; }
    public Verdict expected() { return expected; }
    public Verdict predicted() { return predicted; }
    public String refusalReason() { return refusalReason; }
    public String basisClause() { return basisClause; }
  }

  /** 对拍结果 */
  public static final class Result {
    private final List<Case> cases;
    private final List<Row> rows;
    private final Map<Verdict, Map<Verdict, Integer>> matrix;
    private final double precision;
    private final double recall;
    private final double refusalRate;
    private final int exactMatches;
    private final List<String> missed;
    private final List<String> wrong;
    private final List<String> shouldRefuse;

    Result(List<Case> cases, List<Row> rows, Map<Verdict, Map<Verdict, Integer>> matrix,
           double precision, double recall, double refusalRate, int exactMatches,
           List<String> missed, List<String> wrong, List<String> shouldRefuse) {
      this.cases = Collections.unmodifiableList(new ArrayList<>(cases));
      this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
      this.matrix = Collections.unmodifiableMap(matrix);
      this.precision = precision;
      this.recall = recall;
      this.refusalRate = refusalRate;
      this.exactMatches = exactMatches;
      this.missed = Collections.unmodifiableList(new ArrayList<>(missed));
      this.wrong = Collections.unmodifiableList(new ArrayList<>(wrong));
      this.shouldRefuse = Collections.unmodifiableList(new ArrayList<>(shouldRefuse));
    }

    public List<Case> cases() { return cases; }
    public List<Row> rows() { return rows; }
    public Map<Verdict, Map<Verdict, Integer>> matrix() { return matrix; }
    public double precision() { return precision; }
    public double recall() { return recall; }
    public double refusalRate() { return refusalRate; }
    public int exactMatches() { return exactMatches; }
    public List<String> missed() { return missed; }
    public List<String> wrong() { return wrong; }
    public List<String> shouldRefuse() { return shouldRefuse; }
    public boolean gatePassed() {
      return precision >= PRECISION_GATE && recall >= RECALL_GATE
          && refusalRate >= REFUSAL_GATE;
    }
  }

  /** @return 默认金标准路径 */
  public static Path defaultCasesPath() {
    return Paths.get("tests", "gold", "cases.jsonl");
  }

  /** 读取金标准 */
  public static List<Case> load(Path path) throws IOException {
    List<Case> cases = new ArrayList<>();
    List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
    for (int i = 0; i < lines.size(); i++) {
      String line = lines.get(i);
      if (line.trim().isEmpty()) {
        continue;
      }
      Map<String, Object> root = JsonKit.parseObject(line);
      Map<String, Object> input = JsonKit.asObject(root.get("input"), "input");
      ChargeItem left = item(JsonKit.asObject(input.get("left"), "input.left"), i * 2 + 1,
          JsonKit.str(root.get("source")));
      ChargeItem right = item(JsonKit.asObject(input.get("right"), "input.right"), i * 2 + 2,
          JsonKit.str(root.get("source")));
      Verdict expected = parseVerdict(JsonKit.str(root.get("expected_verdict")));
      cases.add(new Case(JsonKit.str(root.get("case_id")), left, right, expected,
          JsonKit.str(root.get("expected_basis")),
          JsonKit.boolVal(root.get("is_negative")),
          JsonKit.str(root.get("annotator")), JsonKit.str(root.get("source"))));
    }
    return cases;
  }

  private static ChargeItem item(Map<String, Object> map, int row, String caseSource) {
    String scope = JsonKit.str(map.get("scope"));
    SourceKind kind = caseSource.contains("官方") ? SourceKind.OFFICIAL_CATALOG
        : SourceKind.FILE_DROP;
    SourceRef source = new SourceRef("tests/gold/cases.jsonl", row,
        scope.isEmpty() ? "v1" : "scope=" + scope, kind);
    List<String> aliases = new ArrayList<>();
    if (map.get("aliases") instanceof List) {
      for (Object alias : JsonKit.asArray(map.get("aliases"), "aliases")) {
        String value = JsonKit.str(alias);
        if (!value.isEmpty()) {
          aliases.add(value);
        }
      }
    }
    return ChargeItem.builder()
        .code(JsonKit.str(map.get("code")))
        .name(JsonKit.str(map.get("name")))
        .aliases(aliases)
        .content(JsonKit.nullableStr(map.get("content")))
        .categoryCode(JsonKit.nullableStr(map.get("category_code")))
        .officialCode(JsonKit.nullableStr(map.get("official_code")))
        .status(Status.parse(JsonKit.str(map.get("status"))))
        .source(source)
        .build();
  }

  private static Verdict parseVerdict(String raw) {
    return switch (raw.trim().toLowerCase(Locale.ROOT)) {
      case "duplicate" -> Verdict.DUPLICATE;
      case "contained" -> Verdict.CONTAINED;
      case "unrelated" -> Verdict.UNRELATED;
      default -> Verdict.UNKNOWN;
    };
  }

  /** @return 对指定案例集跑离线判定器的对拍结果 */
  public static Result run(List<Case> cases) {
    return run(cases, new OfflineDeterministicJudge());
  }

  public static Result run(List<Case> cases, OfflineDeterministicJudge judge) {
    Map<Verdict, Map<Verdict, Integer>> matrix = new LinkedHashMap<>();
    for (Verdict expected : Verdict.values()) {
      Map<Verdict, Integer> row = new LinkedHashMap<>();
      for (Verdict predicted : Verdict.values()) {
        row.put(predicted, 0);
      }
      matrix.put(expected, row);
    }
    List<Row> rows = new ArrayList<>();
    int tp = 0;
    int fp = 0;
    int fn = 0;
    int unknown = 0;
    int exact = 0;
    List<String> missed = new ArrayList<>();
    List<String> wrong = new ArrayList<>();
    List<String> shouldRefuse = new ArrayList<>();

    for (Case item : cases) {
      Judgement judgement = judge.judge(item.pair());
      Verdict predicted = judgement.verdict();
      matrix.get(item.expected()).merge(predicted, 1, Integer::sum);
      rows.add(new Row(item.caseId(), item.expected(), predicted,
          judgement.refusalReason(), judgement.basisClause()));
      boolean expectedPositive = positive(item.expected());
      boolean predictedPositive = positive(predicted);
      if (expectedPositive && predictedPositive) {
        tp++;
      } else if (predictedPositive && !expectedPositive) {
        fp++;
      } else if (expectedPositive && !predictedPositive) {
        fn++;
      }
      if (predicted == Verdict.UNKNOWN) {
        unknown++;
      }
      if (item.expected() == predicted) {
        exact++;
      }
      if (expectedPositive && predicted == Verdict.UNRELATED) {
        missed.add(item.caseId());
      }
      if (predictedPositive && (!expectedPositive || item.expected() != predicted)) {
        wrong.add(item.caseId());
      }
      if (item.expected() == Verdict.UNKNOWN && predicted != Verdict.UNKNOWN) {
        shouldRefuse.add(item.caseId());
      }
    }
    int total = cases.size();
    double precision = tp + fp == 0 ? 0.0 : (double) tp / (tp + fp);
    double recall = tp + fn == 0 ? 0.0 : (double) tp / (tp + fn);
    double refusalRate = total == 0 ? 0.0 : (double) unknown / total;
    return new Result(cases, rows, matrix, precision, recall, refusalRate, exact,
        missed, wrong, shouldRefuse);
  }

  private static boolean positive(Verdict verdict) {
    return verdict == Verdict.DUPLICATE || verdict == Verdict.CONTAINED;
  }

  /** @return JSON 报告文本 */
  public static String toJson(Result result) {
    StringBuilder sb = new StringBuilder("{\n");
    sb.append("  \"case_count\": ").append(result.cases().size()).append(",\n");
    sb.append("  \"judge\": \"确定性离线替身 OfflineDeterministicJudge（无真实模型凭证；线上走 OpenAiCompatibleModelGateway）\",\n");
    sb.append("  \"metric_definition\": \"positive=duplicate|contained；unknown 计入拒判率且不计错判\",\n");
    sb.append("  \"exact_matches\": ").append(result.exactMatches()).append(",\n");
    sb.append("  \"matrix\": {");
    boolean firstExpected = true;
    for (Map.Entry<Verdict, Map<Verdict, Integer>> entry : result.matrix().entrySet()) {
      if (!firstExpected) {
        sb.append(',');
      }
      firstExpected = false;
      sb.append('\n').append("    \"").append(entry.getKey().code()).append("\": {");
      boolean firstPredicted = true;
      for (Map.Entry<Verdict, Integer> cell : entry.getValue().entrySet()) {
        if (!firstPredicted) {
          sb.append(',');
        }
        firstPredicted = false;
        sb.append('"').append(cell.getKey().code()).append("\": ").append(cell.getValue());
      }
      sb.append('}');
    }
    sb.append("\n  },\n");
    sb.append("  \"precision\": ").append(round(result.precision())).append(",\n");
    sb.append("  \"recall\": ").append(round(result.recall())).append(",\n");
    sb.append("  \"refusal_rate\": ").append(round(result.refusalRate())).append(",\n");
    sb.append("  \"thresholds\": {\"precision\": ").append(PRECISION_GATE)
        .append(", \"recall\": ").append(RECALL_GATE)
        .append(", \"refusal_rate\": ").append(REFUSAL_GATE).append("},\n");
    sb.append("  \"gate_passed\": ").append(result.gatePassed()).append(",\n");
    sb.append("  \"missed\": ").append(JsonKit.stringArray(result.missed())).append(",\n");
    sb.append("  \"wrong\": ").append(JsonKit.stringArray(result.wrong())).append(",\n");
    sb.append("  \"should_refuse\": ").append(JsonKit.stringArray(result.shouldRefuse())).append(",\n");
    sb.append("  \"cases\": [");
    for (int i = 0; i < result.rows().size(); i++) {
      Row row = result.rows().get(i);
      if (i > 0) {
        sb.append(',');
      }
      sb.append("{\"case_id\":").append(JsonKit.quote(row.caseId()))
          .append(",\"expected\":").append(JsonKit.quote(row.expected().code()))
          .append(",\"predicted\":").append(JsonKit.quote(row.predicted().code()))
          .append(",\"refusal_reason\":").append(JsonKit.quote(row.refusalReason()))
          .append(",\"basis_clause\":").append(JsonKit.quote(row.basisClause())).append('}');
    }
    return sb.append("]\n}\n").toString();
  }

  /** @return Markdown 报告文本 */
  public static String toMarkdown(Result result) {
    StringBuilder sb = new StringBuilder();
    sb.append("# 金标准对拍：混淆矩阵与三数\n\n");
    sb.append("> 判定器：**确定性离线替身** `OfflineDeterministicJudge`（本环境无真实模型凭证）。"
        + "线上唯一模型出口为 `OpenAiCompatibleModelGateway`，本报告三数不代表线上模型指标。\n\n");
    sb.append("- 样本数：").append(result.cases().size()).append('\n');
    sb.append("- precision：").append(String.format("%.4f", result.precision()))
        .append("（门槛 ≥ ").append(PRECISION_GATE).append("）\n");
    sb.append("- recall：").append(String.format("%.4f", result.recall()))
        .append("（门槛 ≥ ").append(RECALL_GATE).append("）\n");
    sb.append("- 拒判率：").append(String.format("%.4f", result.refusalRate()))
        .append("（门槛 ≥ ").append(REFUSAL_GATE).append("）\n");
    sb.append("- 门槛判定：**").append(result.gatePassed() ? "通过" : "不通过")
        .append("**；逐例完全一致 ").append(result.exactMatches()).append(" 例\n\n");
    sb.append("口径：positive = duplicate|contained；unknown 计入拒判率且不计错判。\n\n");
    sb.append("## 混淆矩阵（行=期望，列=实际）\n\n");
    sb.append("| 期望 \\ 实际 | duplicate | contained | unrelated | unknown |\n");
    sb.append("|---|---:|---:|---:|---:|\n");
    for (Verdict expected : Verdict.values()) {
      sb.append('|').append(expected.code()).append('|');
      for (Verdict predicted : Verdict.values()) {
        sb.append(result.matrix().get(expected).get(predicted)).append('|');
      }
      sb.append('\n');
    }
    sb.append("\n## 三类问题清单\n\n");
    sb.append("- 漏判（该认未认）：").append(result.missed()).append('\n');
    sb.append("- 错判（不该认却认 / 认错类）：").append(result.wrong()).append('\n');
    sb.append("- 该拒未拒（期望 unknown 却给了结论）：").append(result.shouldRefuse()).append('\n');
    sb.append("\n## 逐例明细\n\n");
    sb.append("| case_id | 期望 | 实际 | 拒判原因 |\n|---|---|---|---|\n");
    for (Row row : result.rows()) {
      sb.append('|').append(row.caseId()).append('|').append(row.expected().code())
          .append('|').append(row.predicted().code()).append('|')
          .append(row.refusalReason().isEmpty() ? "—" : row.refusalReason()).append("|\n");
    }
    return sb.toString();
  }

  /** @return 误判清单 Markdown */
  public static String toErrorsMarkdown(Result result) {
    StringBuilder sb = new StringBuilder();
    sb.append("# 误判清单（逐条可定点修规则）\n\n");
    Map<String, Case> byId = new LinkedHashMap<>();
    for (Case item : result.cases()) {
      byId.put(item.caseId(), item);
    }
    int count = 0;
    for (Row row : result.rows()) {
      if (row.expected() == row.predicted()) {
        continue;
      }
      count++;
      Case item = byId.get(row.caseId());
      sb.append("## ").append(row.caseId()).append('\n');
      sb.append("- 期望：").append(row.expected().code()).append('\n');
      sb.append("- 实际：").append(row.predicted().code()).append('\n');
      sb.append("- 命中的规则 id：").append(row.predicted() == Verdict.UNKNOWN
          ? "禁答护栏（R5 前置）" : "R5 + 离线判定器").append('\n');
      sb.append("- 缺哪条依据：").append(row.basisClause().isEmpty()
          ? "依据条款缺失" : row.basisClause()).append('\n');
      sb.append("- 人工标注依据：").append(item == null ? "" : item.expectedBasis()).append('\n');
      sb.append("- 拒判原因：").append(row.refusalReason().isEmpty() ? "—" : row.refusalReason())
          .append('\n');
    }
    if (count == 0) {
      sb.append("无误判：金标准 ").append(result.rows().size()).append(" 例逐例一致。\n");
    }
    return sb.toString();
  }

  /** 写三件报告：gold-matrix.json / gold-matrix.md / gold-errors.md */
  public static void writeReports(Path reportsDir, Result result) throws IOException {
    Files.createDirectories(reportsDir);
    Files.writeString(reportsDir.resolve("gold-matrix.json"), toJson(result),
        StandardCharsets.UTF_8);
    Files.writeString(reportsDir.resolve("gold-matrix.md"), toMarkdown(result),
        StandardCharsets.UTF_8);
    Files.writeString(reportsDir.resolve("gold-errors.md"), toErrorsMarkdown(result),
        StandardCharsets.UTF_8);
  }

  private static String round(double value) {
    return String.format(Locale.ROOT, "%.4f", value);
  }
}
