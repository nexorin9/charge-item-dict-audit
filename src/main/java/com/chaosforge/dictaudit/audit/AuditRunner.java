package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.R1SameCodeRule;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 体检内核编排：归一 → 合并占位 → R1/R2/R3/R4/R7 → 出体检表。
 *
 * <p>归一阶段只做口径计算（条目本身在取数层已归一），合并阶段只标出多源候选、
 * 不真的合并——合并由后续调整单流程承担。规模集走同一条链路，但只用于耗时 / 内存断言，
 * 不参与准确率统计。
 */
public final class AuditRunner {

  /** 一次体检的结构化结果。 */
  public static final class AuditRunResult {
    private final List<Finding> findings;
    private final AuditMetrics metrics;
    private final List<String> warnings;
    private final Map<String, Long> stageNanos;
    private final int cycleCount;
    private final int notApplicableCount;
    private final int empiricalCount;
    private final int mergedCandidates;

    AuditRunResult(List<Finding> findings, AuditMetrics metrics, List<String> warnings,
        Map<String, Long> stageNanos, int cycleCount, int notApplicableCount,
        int empiricalCount, int mergedCandidates) {
      this.findings = Collections.unmodifiableList(new ArrayList<>(findings));
      this.metrics = metrics;
      this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
      this.stageNanos = Collections.unmodifiableMap(new LinkedHashMap<>(stageNanos));
      this.cycleCount = cycleCount;
      this.notApplicableCount = notApplicableCount;
      this.empiricalCount = empiricalCount;
      this.mergedCandidates = mergedCandidates;
    }

    public List<Finding> findings() { return findings; }
    public AuditMetrics metrics() { return metrics; }
    public List<String> warnings() { return warnings; }
    public Map<String, Long> stageNanos() { return stageNanos; }
    public int cycleCount() { return cycleCount; }
    public int notApplicableCount() { return notApplicableCount; }
    public int empiricalCount() { return empiricalCount; }
    public int mergedCandidates() { return mergedCandidates; }

    /** @param ruleId 规则号 @return 该规则结论列表 */
    public List<Finding> byRule(String ruleId) {
      List<Finding> result = new ArrayList<>();
      for (Finding finding : findings) {
        if (finding.basis().ruleId().equals(ruleId)) {
          result.add(finding);
        }
      }
      return result;
    }
  }

  /** 2 万条规模跑批结果。 */
  public static final class ScaleResult {
    private final int itemCount;
    private final long totalNanos;
    private final Map<String, Long> stageNanos;
    private final long peakMemoryBytes;
    private final AuditRunResult run;

    ScaleResult(int itemCount, long totalNanos, Map<String, Long> stageNanos,
        long peakMemoryBytes, AuditRunResult run) {
      this.itemCount = itemCount;
      this.totalNanos = totalNanos;
      this.stageNanos = new LinkedHashMap<>(stageNanos);
      this.peakMemoryBytes = peakMemoryBytes;
      this.run = run;
    }

    public int itemCount() { return itemCount; }
    public long totalNanos() { return totalNanos; }
    public double totalMillis() { return totalNanos / 1_000_000.0; }
    public Map<String, Long> stageNanos() { return Collections.unmodifiableMap(stageNanos); }
    public long peakMemoryBytes() { return peakMemoryBytes; }
    public double peakMemoryMegabytes() { return peakMemoryBytes / 1024.0 / 1024.0; }
    public AuditRunResult run() { return run; }
  }

  private AuditRunner() {}

  /** @param items 目录条目 @return 结构化体检结果 */
  public static AuditRunResult run(List<ChargeItem> items) {
    Map<String, Long> stages = new LinkedHashMap<>();

    long start = System.nanoTime();
    int normalized = 0;
    for (ChargeItem item : items) {
      if (item.code() != null && item.name() != null) {
        normalized++;
      }
    }
    stages.put("归一", System.nanoTime() - start);

    start = System.nanoTime();
    Map<String, Integer> sourceCount = new LinkedHashMap<>();
    for (ChargeItem item : items) {
      sourceCount.merge(item.code(), 1, Integer::sum);
    }
    int mergedCandidates = 0;
    for (Integer count : sourceCount.values()) {
      if (count > 1) {
        mergedCandidates++;
      }
    }
    stages.put("合并占位", System.nanoTime() - start);

    start = System.nanoTime();
    List<Finding> r1 = R1SameCodeRule.evaluate(items);
    stages.put("R1", System.nanoTime() - start);

    start = System.nanoTime();
    CycleDetector.Analysis cycleAnalysis = R2CycleRule.analyze(items);
    List<Finding> r2 = R2CycleRule.evaluate(items);
    stages.put("R2", System.nanoTime() - start);

    start = System.nanoTime();
    R3DanglingParentRule.Analysis r3Analysis = R3DanglingParentRule.analyze(items);
    List<Finding> r3 = R3DanglingParentRule.evaluate(items);
    stages.put("R3", System.nanoTime() - start);

    start = System.nanoTime();
    R4CategoryRule.Analysis r4Analysis = R4CategoryRule.analyze(items);
    List<Finding> r4 = R4CategoryRule.evaluate(items);
    stages.put("R4", System.nanoTime() - start);

    start = System.nanoTime();
    List<Finding> r7 = R7MultiParentRule.evaluate(items);
    stages.put("R7", System.nanoTime() - start);

    start = System.nanoTime();
    List<Finding> findings = new ArrayList<>();
    findings.addAll(r1);
    findings.addAll(r2);
    findings.addAll(r3);
    findings.addAll(r4);
    findings.addAll(r7);
    AuditMetrics metrics = buildMetrics(items, findings, cycleAnalysis, r3Analysis, r4Analysis,
        normalized, mergedCandidates);
    stages.put("汇总", System.nanoTime() - start);

    List<String> warnings = new ArrayList<>(cycleAnalysis.warnings());
    return new AuditRunResult(findings, metrics, warnings, stages,
        cycleAnalysis.cycles().size(), r4Analysis.notApplicableCount(),
        R7MultiParentRule.countEmpirical(findings), mergedCandidates);
  }

  private static AuditMetrics buildMetrics(
      List<ChargeItem> items, List<Finding> findings, CycleDetector.Analysis cycles,
      R3DanglingParentRule.Analysis r3, R4CategoryRule.Analysis r4,
      int normalized, int mergedCandidates) {
    AuditMetrics metrics = new AuditMetrics();
    metrics.put(MetricsLabels.ITEM_COUNT, items.size());
    metrics.put(MetricsLabels.FINDING_COUNT, findings.size());
    metrics.put(MetricsLabels.SAME_CODE_ITEM_COUNT, countByRule(findings, "R1"));
    metrics.put(MetricsLabels.SAME_CODE_GROUP_COUNT, R1SameCodeRule.countDuplicateGroups(items));
    metrics.put(MetricsLabels.SUSPECT_DUPLICATE_CANDIDATE_COUNT, countByRule(findings, "R1"));
    metrics.put(MetricsLabels.MAX_HIERARCHY_DEPTH, maxDepth(items));
    metrics.put(MetricsLabels.DISABLED_PARENT_ITEM_COUNT, r3.disabledParentCount());
    metrics.put("归一条目数", normalized);
    metrics.put("多源候选组数", mergedCandidates);
    metrics.put("成环数", cycles.cycles().size());
    metrics.put("孤儿条目数", r3.orphanCount());
    metrics.put("跨源父级冲突条目数", r3.conflictCount());
    metrics.put("根节点歧义条目数", r3.ambiguousCount());
    metrics.put("R4不适用条目数", r4.notApplicableCount());
    metrics.put("R4类别错挂条目数", r4.mismatchCount());
    metrics.put("经验推断结论数", R7MultiParentRule.countEmpirical(findings));

    List<Object> cyclePaths = new ArrayList<>();
    for (CycleDetector.Cycle cycle : cycles.cycles()) {
      cyclePaths.add(String.join("→", cycle.path()));
    }
    metrics.putSet("环路径清单", cyclePaths);
    metrics.putSet("告警清单", new ArrayList<>(cycles.warnings()));

    Map<String, Object> ruleCounts = new LinkedHashMap<>();
    for (String ruleId : new String[] {"R1", "R2", "R3", "R4", "R7"}) {
      ruleCounts.put(ruleId, countByRule(findings, ruleId));
    }
    metrics.putMap("规则命中分布", ruleCounts);
    return metrics;
  }

  private static int countByRule(List<Finding> findings, String ruleId) {
    int count = 0;
    for (Finding finding : findings) {
      if (finding.basis().ruleId().equals(ruleId)) {
        count++;
      }
    }
    return count;
  }

  /** 最大层级深度；带备忘录的迭代上溯，遇环按已访问集合封顶，2 万条深链也是 O(n)。 */
  static int maxDepth(List<ChargeItem> items) {
    Map<String, ChargeItem> byCode = new LinkedHashMap<>();
    for (ChargeItem item : items) {
      byCode.putIfAbsent(item.code(), item);
    }
    Map<String, Integer> memo = new LinkedHashMap<>();
    int max = 0;
    for (ChargeItem item : items) {
      if (memo.containsKey(item.code())) {
        max = Math.max(max, memo.get(item.code()));
        continue;
      }
      List<String> path = new ArrayList<>();
      java.util.Set<String> inPath = new java.util.HashSet<>();
      String cursor = item.code();
      while (cursor != null && !memo.containsKey(cursor) && inPath.add(cursor)) {
        path.add(cursor);
        ChargeItem current = byCode.get(cursor);
        cursor = current == null ? null : current.parentCode();
      }
      int depth = cursor == null ? 0 : memo.getOrDefault(cursor, 0);
      for (int i = path.size() - 1; i >= 0; i--) {
        depth++;
        memo.put(path.get(i), depth);
      }
      max = Math.max(max, depth);
    }
    return max;
  }

  /**
   * 2 万条规模集：500 条同码（各 2 行）、200 组互环、300 条挂停用父级，其余为正常条目。
   * 数据完全确定性生成，规模集只参与耗时 / 内存断言。
   */
  public static ScaleResult runScale(int count) {
    if (count < 1000) {
      throw new IllegalArgumentException("规模集条数至少 1000，实际 " + count);
    }
    List<ChargeItem> items = buildScaleItems(count);
    Runtime runtime = Runtime.getRuntime();
    long before = usedMemory(runtime);
    long start = System.nanoTime();
    AuditRunResult run = run(items);
    long total = System.nanoTime() - start;
    long peak = Math.max(before, usedMemory(runtime));
    return new ScaleResult(items.size(), total, run.stageNanos(), peak, run);
  }

  private static long usedMemory(Runtime runtime) {
    return runtime.totalMemory() - runtime.freeMemory();
  }

  private static List<ChargeItem> buildScaleItems(int count) {
    List<ChargeItem> items = new ArrayList<>(count);
    int row = 2;
    // 500 组同码 × 2 行 = 1000 条。
    for (int i = 1; i <= 500; i++) {
      String code = String.format("DUP%06d", i);
      items.add(scaleItem(code, "重复项" + i, null, "01", i, row++, Status.ACTIVE));
      items.add(scaleItem(code, "重复项别名" + i, null, "01", i, row++, Status.ACTIVE));
    }
    // 200 组互环 × 2 条 = 400 条。
    for (int i = 1; i <= 200; i++) {
      String a = String.format("CYC%06dA", i);
      String b = String.format("CYC%06dB", i);
      items.add(scaleItem(a, "环甲" + i, b, "02", 500 + i, row++, Status.ACTIVE));
      items.add(scaleItem(b, "环乙" + i, a, "02", 500 + i, row++, Status.ACTIVE));
    }
    // 300 个停用父级 + 300 个挂上去的子项 = 600 条。
    for (int i = 1; i <= 300; i++) {
      String parent = String.format("DSP%06d", i);
      items.add(scaleItem(parent, "停用父级" + i, null, "03", 700 + i, row++, Status.DISABLED));
      items.add(scaleItem(String.format("DSP%06dC", i), "挂停用子项" + i,
          parent, "03", 700 + i, row++, Status.ACTIVE));
    }
    // 其余正常条目：唯一码、类别与官方码前缀一致。
    int remaining = count - items.size();
    for (int i = 1; i <= remaining; i++) {
      String code = String.format("NRM%06d", i);
      items.add(scaleItem(code, "正常项" + i, null, "01", 1000 + i, row++, Status.ACTIVE));
    }
    return items;
  }

  private static ChargeItem scaleItem(
      String code, String name, String parent, String category, int officialSeq,
      int row, Status status) {
    String official = category + String.format("%07d", officialSeq % 10_000_000);
    return ChargeItem.builder()
        .code(code)
        .name(name)
        .parentCode(parent)
        .categoryCode(category)
        .officialCode(official)
        .content("含检查步骤")
        .status(status)
        .source(new SourceRef("scale-20k.xlsx", row, "2024年版", SourceKind.FILE_DROP))
        .build();
  }

  /** @param reportsDir reports 目录 @param result 规模结果 @throws IOException 写文件失败 */
  public static void writeScaleReport(Path reportsDir, ScaleResult result) throws IOException {
    Files.createDirectories(reportsDir);
    StringBuilder sb = new StringBuilder();
    sb.append("# 2 万条目录规模体检报告\n\n");
    sb.append("数据隔离声明：规模集只参与耗时与内存断言，**不参与准确率统计**；")
      .append("准确率只认 tests/gold/。\n\n");
    sb.append("| 指标 | 数值 |\n|---|---|\n");
    sb.append("| 条目数 | ").append(result.itemCount()).append(" |\n");
    sb.append("| 端到端耗时（毫秒） | ").append(String.format("%.2f", result.totalMillis())).append(" |\n");
    sb.append("| 峰值内存估算（MB） | ").append(String.format("%.2f", result.peakMemoryMegabytes())).append(" |\n");
    sb.append("| 命中结论条数 | ").append(result.run().findings().size()).append(" |\n");
    sb.append("| 成环数 | ").append(result.run().cycleCount()).append(" |\n");
    sb.append("| 不适用条目数 | ").append(result.run().notApplicableCount()).append(" |\n");
    sb.append("| 经验推断结论数 | ").append(result.run().empiricalCount()).append(" |\n");
    sb.append("| 告警数 | ").append(result.run().warnings().size()).append(" |\n\n");
    sb.append("## 分阶段耗时（毫秒）\n\n");
    sb.append("| 阶段 | 耗时 |\n|---|---|\n");
    for (Map.Entry<String, Long> entry : result.stageNanos().entrySet()) {
      sb.append("| ").append(entry.getKey()).append(" | ")
        .append(String.format("%.3f", entry.getValue() / 1_000_000.0)).append(" |\n");
    }
    sb.append("\n构造口径：500 条同码、200 组互环、300 条挂停用父级，其余为正常条目。\n");
    Files.writeString(reportsDir.resolve("scale-20k.md"), sb.toString(), StandardCharsets.UTF_8);
  }
}
