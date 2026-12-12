package com.chaosforge.dictaudit.audit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 体检表出表：固定三列 {@code metric / metric_value / metric_type}。
 *
 * <p>形态沿用「跑度量 → 出表」主路径的出表约定——三列顺序固定、值与类型分列，
 * 三态指标各自标出类型（{@code single_value} / {@code list_value} / {@code map_value}）。
 *
 * <p>为什么坚持三列而不是自由列：同一张表要能贴进邮件、能进 Excel、能被人扫一眼，
 * 列结构必须可预期。
 */
public final class ResultsToTable {

  /** 表头列名，顺序固定。 */
  public static final String COLUMN_METRIC = "metric";

  /** 表头列名，顺序固定。 */
  public static final String COLUMN_METRIC_VALUE = "metric_value";

  /** 表头列名，顺序固定。 */
  public static final String COLUMN_METRIC_TYPE = "metric_type";

  /** 单值指标的类型标记。 */
  public static final String TYPE_SINGLE = "single_value";

  /** 列表指标的类型标记。 */
  public static final String TYPE_LIST = "list_value";

  /** 映射指标的类型标记。 */
  public static final String TYPE_MAP = "map_value";

  /** 体检表的一行。 */
  public static final class Row {
    private final String metric;
    private final String metricValue;
    private final String metricType;

    Row(String metric, String metricValue, String metricType) {
      this.metric = metric;
      this.metricValue = metricValue;
      this.metricType = metricType;
    }

    /** @return 指标名 */
    public String metric() {
      return metric;
    }

    /** @return 指标值 */
    public String metricValue() {
      return metricValue;
    }

    /** @return 指标类型 */
    public String metricType() {
      return metricType;
    }
  }

  private ResultsToTable() {}

  /**
   * @param metrics 指标容器
   * @return 三列体检表，顺序：单值 → 列表 → 映射，各自按指标名排序
   */
  public static List<Row> toRows(AuditMetrics metrics) {
    List<Row> rows = new ArrayList<>();

    List<String> singleKeys = new ArrayList<>(metrics.getData().keySet());
    singleKeys.sort(String::compareTo);
    for (String key : singleKeys) {
      rows.add(new Row(escape(key), escape(String.valueOf(metrics.getData().get(key))), TYPE_SINGLE));
    }

    List<String> listKeys = new ArrayList<>(metrics.getListData().keySet());
    listKeys.sort(String::compareTo);
    for (String key : listKeys) {
      for (Object value : metrics.getListData().get(key)) {
        rows.add(new Row(escape(key), escape(String.valueOf(value)), TYPE_LIST));
      }
    }

    List<String> mapKeys = new ArrayList<>(metrics.getMapData().keySet());
    mapKeys.sort(String::compareTo);
    for (String key : mapKeys) {
      Map<String, Object> values = new LinkedHashMap<>(metrics.getMapData().get(key));
      for (Map.Entry<String, Object> entry : values.entrySet()) {
        rows.add(new Row(escape(key), escape(entry.getKey() + " " + entry.getValue()), TYPE_MAP));
      }
    }

    return rows;
  }

  /** @return 固定三列表头 */
  public static List<String> header() {
    return List.of(COLUMN_METRIC, COLUMN_METRIC_VALUE, COLUMN_METRIC_TYPE);
  }

  /** 制表符与换行符在表格里必须转义，否则表格结构会被打乱。 */
  private static String escape(String value) {
    return value.replace("\t", " ").replace("\r", " ").replace("\n", " ");
  }
}
