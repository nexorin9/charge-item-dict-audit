package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.io.ReadResult;
import com.chaosforge.dictaudit.rules.Finding;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 一次体检的产出：结论 + 指标 + 取数情况。
 */
public final class AuditReport {

  private final List<Finding> findings;
  private final AuditMetrics metrics;
  private final ReadResult readResult;

  public AuditReport(List<Finding> findings, AuditMetrics metrics, ReadResult readResult) {
    this.findings = Collections.unmodifiableList(new ArrayList<>(findings));
    this.metrics = metrics;
    this.readResult = readResult;
  }

  /** @return 逐条结论 */
  public List<Finding> findings() {
    return findings;
  }

  /** @return 体检指标容器 */
  public AuditMetrics metrics() {
    return metrics;
  }

  /** @return 取数结果（条目 / 失败行 / 警告） */
  public ReadResult readResult() {
    return readResult;
  }

  /** @return 结论条数 */
  public int findingCount() {
    return findings.size();
  }
}
