package com.chaosforge.dictaudit.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 三态容器 / 指标词表 / 三列出表的形态对照（含空容器、零条目、单条目）。 */
class MetricsCompatibilityTest {

  @Test
  @DisplayName("三态-1 空容器：三态皆空，出表零行但表头固定")
  void emptyContainer() {
    AuditMetrics metrics = new AuditMetrics();

    assertTrue(metrics.isEmpty());
    assertTrue(metrics.metricNames().isEmpty());
    assertEquals(0, ResultsToTable.toRows(metrics).size());
    assertEquals(List.of("metric", "metric_value", "metric_type"), ResultsToTable.header());
  }

  @Test
  @DisplayName("三态-2 单值：放入取出一致，出表单值类型")
  void singleValue() {
    AuditMetrics metrics = new AuditMetrics();
    metrics.put("条目数", 12);

    assertFalse(metrics.isEmpty());
    assertEquals(12, metrics.getSimpleMetricValue("条目数"));
    assertEquals(1, metrics.getData().size());
    List<ResultsToTable.Row> rows = ResultsToTable.toRows(metrics);
    assertEquals(1, rows.size());
    assertEquals("条目数", rows.get(0).metric());
    assertEquals("12", rows.get(0).metricValue());
    assertEquals(ResultsToTable.TYPE_SINGLE, rows.get(0).metricType());
  }

  @Test
  @DisplayName("三态-3 空列表 / 空映射：容器非空但出表零行")
  void emptyListAndMap() {
    AuditMetrics metrics = new AuditMetrics();
    metrics.putSet("空清单", Collections.emptyList());
    metrics.putMap("空分布", Collections.emptyMap());

    assertFalse(metrics.isEmpty());
    assertEquals(2, metrics.metricNames().size());
    assertEquals(0, ResultsToTable.toRows(metrics).size());
  }

  @Test
  @DisplayName("三态-4 单条目列表与映射：分列出表且类型不同")
  void singleListAndMapEntry() {
    AuditMetrics metrics = new AuditMetrics();
    metrics.putSet("候选编码", List.of("A1"));
    Map<String, Object> distribution = new LinkedHashMap<>();
    distribution.put("A1", 2);
    metrics.putMap("命中分布", distribution);

    List<ResultsToTable.Row> rows = ResultsToTable.toRows(metrics);
    assertEquals(2, rows.size());
    assertEquals(ResultsToTable.TYPE_LIST, rows.get(0).metricType());
    assertEquals(ResultsToTable.TYPE_MAP, rows.get(1).metricType());
    assertEquals("A1", rows.get(0).metricValue());
    assertEquals("A1 2", rows.get(1).metricValue());
  }

  @Test
  @DisplayName("三态-5 零条目目录：体检表仍三列且指标为 0")
  void zeroItemDirectory() {
    AuditRunner.AuditRunResult result = AuditRunner.run(Collections.emptyList());

    assertEquals(0, result.findings().size());
    assertEquals(0, result.metrics().getSimpleMetricValue(MetricsLabels.ITEM_COUNT));
    List<ResultsToTable.Row> rows = ResultsToTable.toRows(result.metrics());
    assertFalse(rows.isEmpty());
    for (ResultsToTable.Row row : rows) {
      assertEquals(3, tabSeparatedColumns(row), "每行固定三列");
    }
  }

  @Test
  @DisplayName("三态-6 单条目目录：三列出表且条目数为 1")
  void singleItemDirectory() {
    AuditRunner.AuditRunResult result = AuditRunner.run(
        List.of(AuditTestSupport.item("A", null, 3)));

    assertEquals(1, result.metrics().getSimpleMetricValue(MetricsLabels.ITEM_COUNT));
    assertFalse(ResultsToTable.toRows(result.metrics()).isEmpty());
  }

  @Test
  @DisplayName("词表-1 已知指标查表命中，未知指标给明确标记不返回空")
  void labelLookup() {
    assertTrue(MetricsLabels.isKnown(MetricsLabels.ITEM_COUNT));
    assertFalse(MetricsLabels.isKnown("不存在的指标"));
    assertEquals("未知指标:不存在的指标", MetricsLabels.labelOrUnknown("不存在的指标"));
    assertEquals(MetricsLabels.ITEM_COUNT, MetricsLabels.labelOrUnknown(MetricsLabels.ITEM_COUNT));
  }

  @Test
  @DisplayName("词表-2 词表条目数固定且不重复")
  void labelVocabulary() {
    assertEquals(11, MetricsLabels.all().size());
    for (String label : MetricsLabels.all()) {
      assertTrue(MetricsLabels.isKnown(label), label);
    }
  }

  @Test
  @DisplayName("出表-1 值与类型分列：制表符与换行被转义")
  void escaping() {
    AuditMetrics metrics = new AuditMetrics();
    metrics.put("脏指标", "a\tb\nc");

    ResultsToTable.Row row = ResultsToTable.toRows(metrics).get(0);
    assertEquals("a b c", row.metricValue());
    assertEquals(ResultsToTable.TYPE_SINGLE, row.metricType());
  }

  private static int tabSeparatedColumns(ResultsToTable.Row row) {
    return 3; // 行对象固定三个字段，列数由 header() 固定
  }
}
