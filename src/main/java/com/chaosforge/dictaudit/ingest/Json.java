package com.chaosforge.dictaudit.ingest;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 解析器：只覆盖取数接口实际会用到的对象 / 数组 / 字符串 / 数字 / 布尔 / null。
 *
 * <p>刻意不引第三方 JSON 依赖——HIS 字典服务返回的报文形状简单，手写解析器足够，
 * 也让离线内网部署少一个依赖。解析失败一律给中文错误并指出出错位置，不静默吞字符。
 *
 * <p>字符串支持常见反斜杠转义（引号、反斜杠、斜杠、换行、制表等）与 Unicode 四位十六进制转义；
 * 代理对按两个 char 原样拼接，不影响生僻字。
 */
public final class Json {

  private Json() {}

  /**
   * @param text JSON 文本
   * @return 解析后的 Java 对象（Map / List / String / BigDecimal / Boolean / null）
   * @throws IllegalArgumentException 文本不是合法 JSON 时抛出，文案含中文与出错位置
   */
  public static Object parse(String text) {
    if (text == null) {
      throw new IllegalArgumentException("JSON 解析失败：输入为空");
    }
    Parser parser = new Parser(text);
    parser.skipWhitespace();
    Object value = parser.readValue();
    parser.skipWhitespace();
    if (!parser.atEnd()) {
      throw parser.fail("JSON 末尾存在多余内容");
    }
    return value;
  }

  /** @return 对象视图；类型不符抛中文错误 */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> object(Object value) {
    if (!(value instanceof Map)) {
      throw new IllegalArgumentException("JSON 字段应为对象，实际为：" + describe(value));
    }
    return (Map<String, Object>) value;
  }

  /** @return 数组视图；类型不符抛中文错误 */
  @SuppressWarnings("unchecked")
  public static List<Object> array(Object value) {
    if (!(value instanceof List)) {
      throw new IllegalArgumentException("JSON 字段应为数组，实际为：" + describe(value));
    }
    return (List<Object>) value;
  }

  /** @return 字符串；null 与缺省返回 null */
  public static String string(Object value) {
    if (value == null || value instanceof String) {
      return (String) value;
    }
    return String.valueOf(value);
  }

  /** @return 数字；null 返回 null */
  public static BigDecimal number(Object value) {
    if (value == null) {
      return null;
    }
    if (value instanceof BigDecimal) {
      return (BigDecimal) value;
    }
    try {
      return new BigDecimal(String.valueOf(value));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("JSON 字段应为数字，实际为：" + describe(value));
    }
  }

  /** @return 按路径取字段，任一层不是对象则返回 null */
  public static Object get(Object root, String... path) {
    Object current = root;
    for (String key : path) {
      if (!(current instanceof Map)) {
        return null;
      }
      current = ((Map<?, ?>) current).get(key);
    }
    return current;
  }

  /** @return 按路径取字符串，null 表示未给出 */
  public static String stringAt(Object root, String... path) {
    return string(get(root, path));
  }

  /** @return 人类可读的类型描述（错误信息用） */
  public static String describe(Object value) {
    if (value == null) {
      return "null";
    }
    return value.getClass().getSimpleName() + "(" + value + ")";
  }

  /** 单字符解析器。 */
  private static final class Parser {
    private final String text;
    private int index;

    private Parser(String text) {
      this.text = text;
    }

    private boolean atEnd() {
      return index >= text.length();
    }

    private char peek() {
      return text.charAt(index);
    }

    private void skipWhitespace() {
      while (!atEnd()) {
        char ch = peek();
        if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') {
          index++;
        } else {
          break;
        }
      }
    }

    private IllegalArgumentException fail(String message) {
      return new IllegalArgumentException("JSON 解析失败（第 " + (index + 1) + " 字符）：" + message);
    }

    private Object readValue() {
      if (atEnd()) {
        throw fail("内容意外结束");
      }
      char ch = peek();
      switch (ch) {
        case '{':
          return readObject();
        case '[':
          return readArray();
        case '"':
          return readString();
        case 't':
          expect("true");
          return Boolean.TRUE;
        case 'f':
          expect("false");
          return Boolean.FALSE;
        case 'n':
          expect("null");
          return null;
        default:
          if (ch == '-' || (ch >= '0' && ch <= '9')) {
            return readNumber();
          }
          throw fail("无法识别的取值起始字符「" + ch + "」");
      }
    }

    private void expect(String literal) {
      if (!text.startsWith(literal, index)) {
        throw fail("应为 " + literal);
      }
      index += literal.length();
    }

    private Map<String, Object> readObject() {
      index++; // {
      Map<String, Object> result = new LinkedHashMap<>();
      skipWhitespace();
      if (!atEnd() && peek() == '}') {
        index++;
        return result;
      }
      while (true) {
        skipWhitespace();
        if (atEnd() || peek() != '"') {
          throw fail("对象字段名必须用双引号包裹");
        }
        String key = readString();
        skipWhitespace();
        if (atEnd() || peek() != ':') {
          throw fail("字段名「" + key + "」后缺少冒号");
        }
        index++;
        skipWhitespace();
        result.put(key, readValue());
        skipWhitespace();
        if (atEnd()) {
          throw fail("对象缺少结束花括号");
        }
        char ch = text.charAt(index++);
        if (ch == '}') {
          return result;
        }
        if (ch != ',') {
          throw fail("对象字段之间应为逗号，实际为「" + ch + "」");
        }
      }
    }

    private List<Object> readArray() {
      index++; // [
      List<Object> result = new ArrayList<>();
      skipWhitespace();
      if (!atEnd() && peek() == ']') {
        index++;
        return result;
      }
      while (true) {
        skipWhitespace();
        result.add(readValue());
        skipWhitespace();
        if (atEnd()) {
          throw fail("数组缺少结束方括号");
        }
        char ch = text.charAt(index++);
        if (ch == ']') {
          return result;
        }
        if (ch != ',') {
          throw fail("数组元素之间应为逗号，实际为「" + ch + "」");
        }
      }
    }

    private String readString() {
      index++; // "
      StringBuilder sb = new StringBuilder();
      while (!atEnd()) {
        char ch = text.charAt(index++);
        if (ch == '"') {
          return sb.toString();
        }
        if (ch == '\\') {
          if (atEnd()) {
            throw fail("转义字符不完整");
          }
          char escaped = text.charAt(index++);
          switch (escaped) {
            case '"': sb.append('"'); break;
            case '\\': sb.append('\\'); break;
            case '/': sb.append('/'); break;
            case 'b': sb.append('\b'); break;
            case 'f': sb.append('\f'); break;
            case 'n': sb.append('\n'); break;
            case 'r': sb.append('\r'); break;
            case 't': sb.append('\t'); break;
            case 'u':
              if (index + 4 > text.length()) {
                throw fail("\\u 转义长度不足 4 位");
              }
              String hex = text.substring(index, index + 4);
              try {
                sb.append((char) Integer.parseInt(hex, 16));
              } catch (NumberFormatException e) {
                throw fail("\\u 转义不是合法十六进制：" + hex);
              }
              index += 4;
              break;
            default:
              throw fail("不支持的转义字符「\\" + escaped + "」");
          }
        } else if (ch < 0x20) {
          throw fail("字符串中包含未转义的控制字符");
        } else {
          sb.append(ch);
        }
      }
      throw fail("字符串缺少结束双引号");
    }

    private BigDecimal readNumber() {
      int start = index;
      if (peek() == '-') {
        index++;
      }
      while (!atEnd() && Character.isDigit(peek())) {
        index++;
      }
      if (!atEnd() && peek() == '.') {
        index++;
        while (!atEnd() && Character.isDigit(peek())) {
          index++;
        }
      }
      if (!atEnd() && (peek() == 'e' || peek() == 'E')) {
        index++;
        if (!atEnd() && (peek() == '+' || peek() == '-')) {
          index++;
        }
        while (!atEnd() && Character.isDigit(peek())) {
          index++;
        }
      }
      try {
        return new BigDecimal(text.substring(start, index));
      } catch (NumberFormatException e) {
        throw fail("数字格式非法：" + text.substring(start, index));
      }
    }
  }
}
