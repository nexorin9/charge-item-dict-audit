package com.chaosforge.dictaudit.ingest.support;

import com.chaosforge.dictaudit.ingest.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 四路共享样例的测试装载器：四路都从同一个 shared_catalog.json 出发，
 * 保证一致性比对比的是「同一批条目」而不是四份手抄数据。
 */
public final class SharedFixture {

  public static final Path PATH = Path.of("tests/samples/shared_catalog.json");

  private SharedFixture() {}

  public static Map<String, Object> root() throws IOException {
    return Json.object(Json.parse(Files.readString(PATH)));
  }

  @SuppressWarnings("unchecked")
  public static List<Map<String, Object>> items() throws IOException {
    List<Map<String, Object>> result = new ArrayList<>();
    for (Object item : Json.array(root().get("items"))) {
      result.add((Map<String, Object>) item);
    }
    return result;
  }

  /** @return HIS 接口第 page 页响应（按 size 切片），带 total 与版本 */
  public static String hisResponse(int page, int size) throws IOException {
    List<Map<String, Object>> all = items();
    int from = Math.min((page - 1) * size, all.size());
    int to = Math.min(from + size, all.size());
    StringBuilder sb = new StringBuilder();
    sb.append("{\"code\":0,\"message\":\"ok\",\"version\":\"2024年版\",\"total\":")
      .append(all.size()).append(",\"page\":").append(page)
      .append(",\"size\":").append(size).append(",\"items\":[");
    for (int i = from; i < to; i++) {
      if (i > from) {
        sb.append(',');
      }
      sb.append(toJsonObject(all.get(i)));
    }
    sb.append("]}");
    return sb.toString();
  }

  /** @return 只读视图的列清单（含 parent_code / source_version） */
  public static List<String> jdbcColumns() {
    return List.of(
        "code", "name", "aliases", "parent_code", "category_code",
        "official_code", "content", "status", "price", "source_version");
  }

  /** @return 只读视图的结果集行（按共享样例顺序） */
  public static List<Map<String, String>> jdbcRows() throws IOException {
    List<Map<String, String>> rows = new ArrayList<>();
    for (Map<String, Object> item : items()) {
      Map<String, String> row = new LinkedHashMap<>();
      for (String column : jdbcColumns()) {
        Object value = item.get(column);
        if ("aliases".equals(column) && value instanceof List) {
          row.put(column, String.join("、", Json.array(value).stream().map(v -> Json.string(v)).toList()));
        } else {
          row.put(column, value == null ? "" : Json.string(value));
        }
      }
      rows.add(row);
    }
    return rows;
  }

  /** @return 按内部字段名取共享样例的期望值 */
  public static String field(Map<String, Object> item, String field) {
    return Json.string(item.get(field));
  }

  private static String toJsonObject(Map<String, Object> map) {
    StringBuilder sb = new StringBuilder("{");
    boolean first = true;
    for (Map.Entry<String, Object> entry : map.entrySet()) {
      if (!first) {
        sb.append(',');
      }
      first = false;
      sb.append(quote(entry.getKey())).append(':');
      Object value = entry.getValue();
      if (value instanceof List) {
        sb.append('[');
        List<Object> values = Json.array(value);
        for (int i = 0; i < values.size(); i++) {
          if (i > 0) {
            sb.append(',');
          }
          sb.append(quote(Json.string(values.get(i))));
        }
        sb.append(']');
      } else {
        sb.append(quote(Json.string(value)));
      }
    }
    return sb.append('}').toString();
  }

  private static String quote(String value) {
    if (value == null) {
      return "null";
    }
    StringBuilder sb = new StringBuilder("\"");
    for (int i = 0; i < value.length(); i++) {
      char ch = value.charAt(i);
      switch (ch) {
        case '"': sb.append("\\\""); break;
        case '\\': sb.append("\\\\"); break;
        case '\n': sb.append("\\n"); break;
        case '\r': sb.append("\\r"); break;
        case '\t': sb.append("\\t"); break;
        default: sb.append(ch);
      }
    }
    return sb.append('"').toString();
  }
}
