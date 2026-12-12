package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.io.PriceTableReader;
import com.chaosforge.dictaudit.io.ReadResult;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.R1SameCodeRule;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 体检主路径：读目录 → 归一 → 跑规则 → 出体检表。
 *
 * <p>形态沿用「跑度量 → 出表」主路径：输入一份结构化目录，跑完一遍规则，
 * 产出一份带三列结构的体检表 + 一份逐条结论表。同输入两次运行结果一致（不含模型调用）。
 */
public final class AuditOperation {

  private final PriceTableReader reader;

  public AuditOperation() {
    this(new PriceTableReader());
  }

  public AuditOperation(PriceTableReader reader) {
    this.reader = reader;
  }

  /**
   * @param priceTable 价表文件
   * @return 体检产出
   * @throws IOException 文件不可读
   */
  public AuditReport run(File priceTable) throws IOException {
    ReadResult readResult = reader.read(priceTable);
    List<ChargeItem> items = readResult.items();

    List<Finding> findings = new ArrayList<>();
    findings.addAll(R1SameCodeRule.evaluate(items));

    AuditMetrics metrics = buildMetrics(items, findings, readResult);
    return new AuditReport(findings, metrics, readResult);
  }

  private AuditMetrics buildMetrics(
      List<ChargeItem> items, List<Finding> findings, ReadResult readResult) {
    AuditMetrics metrics = new AuditMetrics();

    metrics.put(MetricsLabels.ITEM_COUNT, items.size());
    metrics.put(MetricsLabels.FINDING_COUNT, findings.size());
    metrics.put(MetricsLabels.SAME_CODE_ITEM_COUNT, countByRule(findings, R1SameCodeRule.RULE_ID));
    metrics.put(MetricsLabels.SAME_CODE_GROUP_COUNT, R1SameCodeRule.countDuplicateGroups(items));
    metrics.put(MetricsLabels.SUSPECT_DUPLICATE_CANDIDATE_COUNT, countByRule(findings, R1SameCodeRule.RULE_ID));
    metrics.put(MetricsLabels.MAX_HIERARCHY_DEPTH, maxDepth(items));
    metrics.put(MetricsLabels.SKIPPED_BLANK_ROW_COUNT, countSkippedBlankRows(readResult));
    metrics.put(MetricsLabels.SKIPPED_HEADER_ROW_COUNT, countSkippedHeaderRows(readResult));
    metrics.put(MetricsLabels.FAILED_ROW_COUNT, readResult.failures().size());
    metrics.put(MetricsLabels.HEADER_ROW_NUMBER, readResult.headerRowNumber());

    // 列表型指标：疑似重复候选的编码清单
    List<Object> candidateCodes = new ArrayList<>();
    for (Finding finding : findings) {
      candidateCodes.add(finding.code());
    }
    metrics.putSet(MetricsLabels.SUSPECT_DUPLICATE_CODE_LIST, candidateCodes);

    // 映射型指标：每个命中编码 → 命中条数
    Map<String, Object> codeHitCount = new LinkedHashMap<>();
    for (Finding finding : findings) {
      codeHitCount.merge(finding.code(), 1, (a, b) -> Integer.parseInt(String.valueOf(a)) + Integer.parseInt(String.valueOf(b)));
    }
    metrics.putMap(MetricsLabels.SAME_CODE_HIT_DISTRIBUTION, codeHitCount);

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

  private static int countSkippedBlankRows(ReadResult readResult) {
    return countWarning(readResult, "跳过空行 ");
  }

  private static int countSkippedHeaderRows(ReadResult readResult) {
    return countWarning(readResult, "跳过重复表头行 ");
  }

  private static int countWarning(ReadResult readResult, String prefix) {
    for (String warning : readResult.warnings()) {
      if (warning.startsWith(prefix)) {
        String digits = warning.substring(prefix.length()).replace(" 行", "").trim();
        try {
          return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
          return 0;
        }
      }
    }
    return 0;
  }

  /**
   * 最大层级深度：按 parent_code 逐级上溯，父级不存在算到顶为止。
   *
   * <p>成环时（SELF 环）不无限上溯，按已访问的层数封顶返回。
   */
  static int maxDepth(List<ChargeItem> items) {
    Map<String, ChargeItem> byCode = new LinkedHashMap<>();
    for (ChargeItem item : items) {
      byCode.putIfAbsent(item.code(), item);
    }
    int max = 0;
    for (ChargeItem item : items) {
      int depth = 1;
      String parent = item.parentCode();
      java.util.Set<String> visited = new java.util.HashSet<>();
      visited.add(item.code());
      while (parent != null && !parent.isEmpty() && visited.add(parent)) {
        ChargeItem parentItem = byCode.get(parent);
        if (parentItem == null) {
          break;
        }
        depth++;
        parent = parentItem.parentCode();
      }
      max = Math.max(max, depth);
    }
    return max;
  }
}
