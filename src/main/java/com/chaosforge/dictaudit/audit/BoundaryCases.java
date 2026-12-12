package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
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
 * 边界用例集加载器（tests/cases/audit-boundary.jsonl）。
 *
 * <p>每行是一个扁平 JSON 对象；相同 {@code case} 的行归为一组（互环、跨源冲突等需要多条）。
 * 深链 / 超长链用 {@code generate=chain} + {@code count} 在加载时展开，避免写出 2 万行文件。
 * 用自带的轻量 JSON 行解析，不引入额外依赖。
 */
public final class BoundaryCases {

  /** 一组边界用例。 */
  public static final class Case {
    private final String id;
    private final String expect;
    private final List<ChargeItem> items;
    private final Map<String, String> raw;

    Case(String id, String expect, List<ChargeItem> items, Map<String, String> raw) {
      this.id = id;
      this.expect = expect;
      this.items = Collections.unmodifiableList(new ArrayList<>(items));
      this.raw = Collections.unmodifiableMap(new LinkedHashMap<>(raw));
    }

    public String id() { return id; }
    public String expect() { return expect; }
    public List<ChargeItem> items() { return items; }
    public Map<String, String> raw() { return raw; }
    public String get(String key) { return raw.get(key); }
  }

  private BoundaryCases() {}

  /** @param path jsonl 路径 @return 用例列表（按文件顺序） */
  public static List<Case> load(Path path) throws IOException {
    List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
    Map<String, List<Map<String, String>>> groups = new LinkedHashMap<>();
    for (String line : lines) {
      String trimmed = line.trim();
      if (trimmed.isEmpty() || trimmed.startsWith("#")) {
        continue;
      }
      Map<String, String> fields = parseFlatObject(trimmed);
      String caseId = fields.get("case");
      if (caseId == null || caseId.isEmpty()) {
        throw new IllegalArgumentException("边界用例缺 case 字段：" + trimmed);
      }
      groups.computeIfAbsent(caseId, key -> new ArrayList<>()).add(fields);
    }

    List<Case> cases = new ArrayList<>();
    for (Map.Entry<String, List<Map<String, String>>> group : groups.entrySet()) {
      List<Map<String, String>> rows = group.getValue();
      Map<String, String> first = rows.get(0);
      List<ChargeItem> items = new ArrayList<>();
      if ("chain".equals(first.get("generate"))) {
        items.addAll(expandChain(first));
      } else {
        for (Map<String, String> row : rows) {
          items.add(toItem(row));
        }
      }
      cases.add(new Case(group.getKey(), value(first, "expect", ""), items, first));
    }
    return cases;
  }

  /** 展开深链 / 超长链：code 递增，parent 指向前一个节点。 */
  private static List<ChargeItem> expandChain(Map<String, String> row) {
    int count = parseInt(value(row, "count", "0"), "count");
    if (count < 1) {
      throw new IllegalArgumentException("chain 用例的 count 必须 ≥1，实际 " + count);
    }
    String prefix = value(row, "prefix", "CHAIN");
    int baseRow = parseInt(value(row, "row", "100"), "row");
    String source = value(row, "source", "price_table_sample.xlsx");
    List<ChargeItem> items = new ArrayList<>(count);
    for (int i = 1; i <= count; i++) {
      String code = prefix + String.format("%06d", i);
      String parent = i == 1 ? null : prefix + String.format("%06d", i - 1);
      items.add(ChargeItem.builder()
          .code(code)
          .name("链节点" + i)
          .parentCode(parent)
          .categoryCode(value(row, "category", "01"))
          .officialCode(value(row, "official", null))
          .content(value(row, "content", null))
          .status(Status.parse(value(row, "status", "启用")))
          .source(new SourceRef(source, baseRow + i, "2024年版", SourceKind.FILE_DROP))
          .build());
    }
    return items;
  }

  /** 把一行字段转成条目。 */
  private static ChargeItem toItem(Map<String, String> row) {
    int rowNumber = parseInt(value(row, "row", "1"), "row");
    String source = value(row, "source", "price_table_sample.xlsx");
    String code = value(row, "code", "");
    String name = value(row, "name", code);
    if (code.isEmpty()) {
      throw new IllegalArgumentException("边界用例缺 code 字段：" + row);
    }
    return ChargeItem.builder()
        .code(code)
        .name(name)
        .parentCode(value(row, "parent", null))
        .categoryCode(value(row, "category", null))
        .officialCode(value(row, "official", null))
        .content(value(row, "content", null))
        .status(Status.parse(value(row, "status", "启用")))
        .source(new SourceRef(source, rowNumber, "2024年版", SourceKind.FILE_DROP))
        .build();
  }

  private static int parseInt(String text, String field) {
    try {
      return Integer.parseInt(text);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("边界用例字段 " + field + " 不是整数：" + text);
    }
  }

  private static String value(Map<String, String> row, String key, String fallback) {
    String value = row.get(key);
    return value == null || value.isEmpty() ? fallback : value;
  }

  /** 极简扁平 JSON 对象解析：只处理一层字符串 / 数字 / true / false / null。 */
  static Map<String, String> parseFlatObject(String line) {
    Map<String, String> result = new LinkedHashMap<>();
    int i = 0;
    if (i >= line.length() || line.charAt(i++) != '{') {
      throw new IllegalArgumentException("边界用例不是 JSON 对象：" + line);
    }
    while (i < line.length()) {
      while (i < line.length() && (Character.isWhitespace(line.charAt(i)) || line.charAt(i) == ',')) {
        i++;
      }
      if (i >= line.length()) {
        break;
      }
      if (line.charAt(i) == '}') {
        break;
      }
      StringSlice keySlice = readString(line, i);
      String key = keySlice.value;
      i = skipWhitespace(line, keySlice.end);
      if (i >= line.length() || line.charAt(i) != ':') {
        throw new IllegalArgumentException("边界用例 JSON 缺冒号：" + line);
      }
      i = skipWhitespace(line, i + 1);
      String value;
      if (i < line.length() && line.charAt(i) == '"') {
        StringSlice parsed = readString(line, i);
        value = parsed.value;
        i = parsed.end;
      } else {
        int start = i;
        while (i < line.length() && line.charAt(i) != ',' && line.charAt(i) != '}') {
          i++;
        }
        value = line.substring(start, i).trim();
      }
      if ("null".equals(value)) {
        value = "";
      }
      result.put(key, value);
    }
    return result;
  }

  /** 带起止位置的字符串读取结果。 */
  private static final class StringSlice {
    final String value;
    final int end;
    StringSlice(String value, int end) { this.value = value; this.end = end; }
  }

  private static StringSlice readString(String line, int start) {
    if (start >= line.length() || line.charAt(start) != '"') {
      throw new IllegalArgumentException("边界用例 JSON 字符串缺引号：" + line);
    }
    StringBuilder sb = new StringBuilder();
    int i = start + 1;
    while (i < line.length()) {
      char c = line.charAt(i++);
      if (c == '"') {
        return new StringSlice(sb.toString(), i);
      }
      if (c == '\\' && i < line.length()) {
        char escaped = line.charAt(i++);
        switch (escaped) {
          case 'n': sb.append('\n'); break;
          case 'r': sb.append('\r'); break;
          case 't': sb.append('\t'); break;
          case '"': sb.append('"'); break;
          case '\\': sb.append('\\'); break;
          default: sb.append(escaped);
        }
      } else {
        sb.append(c);
      }
    }
    throw new IllegalArgumentException("边界用例 JSON 字符串未闭合：" + line);
  }

  private static int skipWhitespace(String line, int i) {
    while (i < line.length() && Character.isWhitespace(line.charAt(i))) {
      i++;
    }
    return i;
  }
}
