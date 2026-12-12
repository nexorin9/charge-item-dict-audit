package com.chaosforge.dictaudit.semantic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 读写工具：项目不引第三方 JSON 依赖，这里只覆盖金标准与模型响应用到的子集
 * （对象 / 数组 / 字符串 / 数字 / 布尔 / null）。
 *
 * <p>解析失败抛 {@link IllegalArgumentException}，文案点名出错位置，绝不静默兜底成空对象。
 */
final class JsonKit {

  private JsonKit() {}

  /** @return 解析出的对象（保持字段顺序） */
  static Map<String, Object> parseObject(String text) {
    if (text == null) {
      throw new IllegalArgumentException("JSON 解析失败：输入为 null");
    }
    Parser parser = new Parser(text);
    parser.skipWhitespace();
    if (parser.peek() != '{') {
      throw new IllegalArgumentException("JSON 解析失败：期望对象起始 '{'，实际为 " + parser.peek());
    }
    Object value = parser.readValue();
    parser.skipWhitespace();
    if (!parser.atEnd()) {
      throw new IllegalArgumentException("JSON 解析失败：对象后存在多余字符（位置 " + parser.pos + "）");
    }
    return asObject(value, "根对象");
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> asObject(Object value, String where) {
    if (!(value instanceof Map)) {
      throw new IllegalArgumentException("JSON 字段 " + where + " 不是对象");
    }
    return (Map<String, Object>) value;
  }

  @SuppressWarnings("unchecked")
  static List<Object> asArray(Object value, String where) {
    if (!(value instanceof List)) {
      throw new IllegalArgumentException("JSON 字段 " + where + " 不是数组");
    }
    return (List<Object>) value;
  }

  /** @return 字符串字段；非字符串（含 null）返回空串 */
  static String str(Object value) {
    return value instanceof String ? (String) value : "";
  }

  /** @return 可空字符串字段 */
  static String nullableStr(Object value) {
    return value instanceof String && !((String) value).isEmpty() ? (String) value : null;
  }

  /** @return 整数字段；缺失或非数字返回 fallback */
  static int intVal(Object value, int fallback) {
    if (value instanceof Number) {
      return ((Number) value).intValue();
    }
    return fallback;
  }

  /** @return 布尔字段 */
  static boolean boolVal(Object value) {
    return Boolean.TRUE.equals(value);
  }

  /** @return JSON 字符串字面量（含引号，转义控制字符） */
  static String quote(String value) {
    if (value == null) {
      return "null";
    }
    StringBuilder sb = new StringBuilder(value.length() + 2).append('"');
    for (int i = 0; i < value.length(); i++) {
      char ch = value.charAt(i);
      switch (ch) {
        case '"': sb.append("\\\""); break;
        case '\\': sb.append("\\\\"); break;
        case '\n': sb.append("\\n"); break;
        case '\r': sb.append("\\r"); break;
        case '\t': sb.append("\\t"); break;
        default:
          if (ch < 0x20) {
            sb.append(String.format("\\u%04x", (int) ch));
          } else {
            sb.append(ch);
          }
      }
    }
    return sb.append('"').toString();
  }

  /** @return 由键值对拼出的 JSON 对象字符串（值为 String 或 Number） */
  static String object(Object... keyValues) {
    StringBuilder sb = new StringBuilder("{");
    for (int i = 0; i + 1 < keyValues.length; i += 2) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(quote(String.valueOf(keyValues[i]))).append(':');
      Object value = keyValues[i + 1];
      if (value instanceof Number || value instanceof Boolean || value == null) {
        sb.append(value == null ? "null" : value);
      } else {
        sb.append(quote(String.valueOf(value)));
      }
    }
    return sb.append('}').toString();
  }

  /** @return 字符串数组字面量 */
  static String stringArray(List<String> values) {
    StringBuilder sb = new StringBuilder("[");
    for (int i = 0; i < values.size(); i++) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(quote(values.get(i)));
    }
    return sb.append(']').toString();
  }

  private static final class Parser {
    private final String text;
    private int pos;

    Parser(String text) {
      this.text = text;
    }

    boolean atEnd() {
      return pos >= text.length();
    }

    char peek() {
      if (atEnd()) {
        throw new IllegalArgumentException("JSON 解析失败：意外的文件结尾（位置 " + pos + "）");
      }
      return text.charAt(pos);
    }

    void skipWhitespace() {
      while (!atEnd() && Character.isWhitespace(text.charAt(pos))) {
        pos++;
      }
    }

    Object readValue() {
      skipWhitespace();
      char ch = peek();
      switch (ch) {
        case '{': return readObject();
        case '[': return readArray();
        case '"': return readString();
        case 't': expect("true"); return Boolean.TRUE;
        case 'f': expect("false"); return Boolean.FALSE;
        case 'n': expect("null"); return null;
        default: return readNumber();
      }
    }

    private void expect(String literal) {
      if (!text.startsWith(literal, pos)) {
        throw new IllegalArgumentException("JSON 解析失败：期望 " + literal + "（位置 " + pos + "）");
      }
      pos += literal.length();
    }

    private Map<String, Object> readObject() {
      pos++;
      Map<String, Object> map = new LinkedHashMap<>();
      skipWhitespace();
      if (peek() == '}') {
        pos++;
        return map;
      }
      while (true) {
        skipWhitespace();
        if (peek() != '"') {
          throw new IllegalArgumentException("JSON 解析失败：对象键必须是字符串（位置 " + pos + "）");
        }
        String key = readString();
        skipWhitespace();
        if (peek() != ':') {
          throw new IllegalArgumentException("JSON 解析失败：对象键后缺 ':'（位置 " + pos + "）");
        }
        pos++;
        map.put(key, readValue());
        skipWhitespace();
        char sep = peek();
        if (sep == '}') {
          pos++;
          return map;
        }
        if (sep != ',') {
          throw new IllegalArgumentException("JSON 解析失败：对象成员后期望 ',' 或 '}'（位置 " + pos + "）");
        }
        pos++;
      }
    }

    private List<Object> readArray() {
      pos++;
      List<Object> list = new ArrayList<>();
      skipWhitespace();
      if (peek() == ']') {
        pos++;
        return list;
      }
      while (true) {
        list.add(readValue());
        skipWhitespace();
        char sep = peek();
        if (sep == ']') {
          pos++;
          return list;
        }
        if (sep != ',') {
          throw new IllegalArgumentException("JSON 解析失败：数组元素后期望 ',' 或 ']'（位置 " + pos + "）");
        }
        pos++;
      }
    }

    private String readString() {
      pos++;
      StringBuilder sb = new StringBuilder();
      while (true) {
        if (atEnd()) {
          throw new IllegalArgumentException("JSON 解析失败：字符串未闭合（位置 " + pos + "）");
        }
        char ch = text.charAt(pos++);
        if (ch == '"') {
          return sb.toString();
        }
        if (ch != '\\') {
          if (ch < 0x20) {
            throw new IllegalArgumentException("JSON 解析失败：字符串含未转义控制字符（位置 " + (pos - 1) + "）");
          }
          sb.append(ch);
          continue;
        }
        if (atEnd()) {
          throw new IllegalArgumentException("JSON 解析失败：转义序列未结束（位置 " + pos + "）");
        }
        char esc = text.charAt(pos++);
        switch (esc) {
          case '"': sb.append('"'); break;
          case '\\': sb.append('\\'); break;
          case '/': sb.append('/'); break;
          case 'b': sb.append('\b'); break;
          case 'f': sb.append('\f'); break;
          case 'n': sb.append('\n'); break;
          case 'r': sb.append('\r'); break;
          case 't': sb.append('\t'); break;
          case 'u':
            if (pos + 4 > text.length()) {
              throw new IllegalArgumentException("JSON 解析失败：\\u 转义长度不足（位置 " + pos + "）");
            }
            try {
              sb.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
            } catch (NumberFormatException e) {
              throw new IllegalArgumentException("JSON 解析失败：\\u 转义非法（位置 " + pos + "）", e);
            }
            pos += 4;
            break;
          default:
            throw new IllegalArgumentException("JSON 解析失败：未知转义 \\" + esc + "（位置 " + (pos - 1) + "）");
        }
      }
    }

    private Number readNumber() {
      int start = pos;
      while (!atEnd() && (Character.isDigit(text.charAt(pos))
          || text.charAt(pos) == '-' || text.charAt(pos) == '+'
          || text.charAt(pos) == '.' || text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
        pos++;
      }
      if (start == pos) {
        throw new IllegalArgumentException("JSON 解析失败：无法识别的值（位置 " + pos + "）");
      }
      String raw = text.substring(start, pos);
      try {
        if (raw.indexOf('.') >= 0 || raw.indexOf('e') >= 0 || raw.indexOf('E') >= 0) {
          return Double.valueOf(raw);
        }
        return Long.valueOf(raw);
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException("JSON 解析失败：非法数字 " + raw + "（位置 " + start + "）", e);
      }
    }
  }
}
