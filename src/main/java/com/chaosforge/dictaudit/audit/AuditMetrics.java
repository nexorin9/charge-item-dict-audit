package com.chaosforge.dictaudit.audit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 体检指标容器：三态——单值 / 列表 / 映射。
 *
 * <p>形态沿用「跑度量 → 出表」主路径的三态结果容器（单值指标、列表指标、键值指标各自成一路，
 * 出表时按类型分列），指标集换成院内价表体检口径。
 *
 * <p>三态的意义在于：同一个「疑似重复候选数」可能是单值 12（只有一个数），也可能是列表
 * （12 条候选的编码清单），也可能是映射（每个编码 → 命中条数）。混在一个 {@code Object}
 * 里出表就会丢类型，所以这里从一开始就分开存。
 */
public final class AuditMetrics {

  private final Map<String, Object> singleValues = new LinkedHashMap<>();
  private final Map<String, List<Object>> listValues = new LinkedHashMap<>();
  private final Map<String, Map<String, Object>> mapValues = new LinkedHashMap<>();

  /**
   * @param key 指标名
   * @param value 指标值
   */
  public void put(String key, Object value) {
    singleValues.put(key, value);
  }

  /**
   * @param key 指标名
   * @param values 指标值列表
   */
  public void putSet(String key, List<?> values) {
    listValues.put(key, new ArrayList<>(values));
  }

  /**
   * @param key 指标名
   * @param values 指标值映射
   */
  public void putMap(String key, Map<String, ?> values) {
    Map<String, Object> copy = new LinkedHashMap<>();
    for (Map.Entry<String, ?> entry : values.entrySet()) {
      copy.put(entry.getKey(), entry.getValue());
    }
    mapValues.put(key, copy);
  }

  /** @return 单值指标 */
  public Map<String, Object> getData() {
    return singleValues;
  }

  /** @return 列表指标 */
  public Map<String, List<Object>> getListData() {
    return listValues;
  }

  /** @return 映射指标 */
  public Map<String, Map<String, Object>> getMapData() {
    return mapValues;
  }

  /** @return 三态都空时为 true */
  public boolean isEmpty() {
    return singleValues.isEmpty() && listValues.isEmpty() && mapValues.isEmpty();
  }

  /**
   * @param key 指标名
   * @return 单值指标取值，不存在时返回 null
   */
  public Object getSimpleMetricValue(String key) {
    return singleValues.get(key);
  }

  /**
   * @param other 另一组指标
   */
  public void importMetrics(AuditMetrics other) {
    singleValues.putAll(other.getData());
    listValues.putAll(other.getListData());
    mapValues.putAll(other.getMapData());
  }

  /** @return 指标名去重后的全集（供界面指标位使用） */
  public List<String> metricNames() {
    Map<String, Boolean> names = new LinkedHashMap<>();
    singleValues.keySet().forEach(name -> names.put(name, Boolean.TRUE));
    listValues.keySet().forEach(name -> names.put(name, Boolean.TRUE));
    mapValues.keySet().forEach(name -> names.put(name, Boolean.TRUE));
    return new ArrayList<>(names.keySet());
  }

  /** @return 供测试与调试使用的快照（只读） */
  public Map<String, Object> snapshot() {
    Map<String, Object> snapshot = new HashMap<>();
    snapshot.put("single", singleValues);
    snapshot.put("list", listValues);
    snapshot.put("map", mapValues);
    return snapshot;
  }
}
