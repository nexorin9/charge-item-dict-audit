package com.chaosforge.dictaudit.audit;

import java.util.Objects;

/**
 * 官方 9 位项目编码解析（1+1+2+2+3 分段 + 类别前缀推导）。
 *
 * <p>分段约定：第 1 段 1 位（大类）、第 2 段 1 位（亚类）、第 3 段 2 位（项目类）、
 * 第 4 段 2 位（项目亚类）、第 5 段 3 位（顺序码）。类别前缀取前两段（前两位），
 * 经 {@link CategoryMapper} 推导到 14 类费用。
 *
 * <p>输入不是「9 位纯数字」时不抛异常，返回 {@code valid=false} 且 {@code error}
 * 以 {@code parse_error} 开头——解析失败是数据质量事件，不是程序崩溃。
 */
public final class OfficialCodeParser {

  /** 解析失败的错误前缀。 */
  public static final String PARSE_ERROR = "parse_error";

  /** 一段解析结果。 */
  public static final class Segment {
    private final int index;
    private final String text;
    private final int start;
    private final int end;

    Segment(int index, String text, int start, int end) {
      this.index = index;
      this.text = text;
      this.start = start;
      this.end = end;
    }

    public int index() { return index; }
    public String text() { return text; }
    public int start() { return start; }
    public int end() { return end; }

    @Override
    public String toString() { return text; }
  }

  /** 一条解析结果。 */
  public static final class ParsedCode {
    private final String raw;
    private final boolean valid;
    private final String error;
    private final java.util.List<Segment> segments;

    ParsedCode(String raw, boolean valid, String error, java.util.List<Segment> segments) {
      this.raw = raw;
      this.valid = valid;
      this.error = error;
      this.segments = java.util.Collections.unmodifiableList(segments);
    }

    public String raw() { return raw; }
    public boolean valid() { return valid; }
    public boolean parseError() { return !valid; }
    public String error() { return error; }
    public java.util.List<Segment> segments() { return segments; }

    /** @return 第 n 段（1 起），越界返回 null */
    public Segment segment(int oneBasedIndex) {
      if (oneBasedIndex < 1 || oneBasedIndex > segments.size()) {
        return null;
      }
      return segments.get(oneBasedIndex - 1);
    }

    /** @return 类别前缀（前两位）；解析失败返回 null */
    public String categoryPrefix() {
      if (!valid) {
        return null;
      }
      return raw.substring(0, 2);
    }

    /** @return 由前缀推导出的 14 类费用；解析失败或前缀未收录返回 unknown */
    public CategoryMapper.CategoryEntry derivedCategory() {
      String prefix = categoryPrefix();
      return prefix == null ? CategoryMapper.UNKNOWN : CategoryMapper.fromOfficialCode(prefix);
    }

    @Override
    public String toString() {
      return valid ? raw + " (" + join() + ")" : PARSE_ERROR + ": " + error;
    }

    private String join() {
      StringBuilder sb = new StringBuilder();
      for (Segment segment : segments) {
        if (sb.length() > 0) {
          sb.append('-');
        }
        sb.append(segment.text());
      }
      return sb.toString();
    }
  }

  private static final int[] WIDTHS = {1, 1, 2, 2, 3};

  private OfficialCodeParser() {}

  /**
   * @param raw 官方码原文，可为 null
   * @return 解析结果；失败时 {@code valid=false}、{@code error} 以 parse_error 开头
   */
  public static ParsedCode parse(String raw) {
    if (raw == null) {
      return failed(null, "官方码缺失");
    }
    String value = raw.trim();
    if (value.length() != 9) {
      return failed(raw, "官方码必须是 9 位纯数字，实际长度 " + value.length());
    }
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c < '0' || c > '9') {
        return failed(raw, "官方码必须是 9 位纯数字，第 " + (i + 1) + " 位不是数字：" + c);
      }
    }
    java.util.List<Segment> segments = new java.util.ArrayList<>(WIDTHS.length);
    int cursor = 0;
    for (int i = 0; i < WIDTHS.length; i++) {
      int end = cursor + WIDTHS[i];
      segments.add(new Segment(i + 1, value.substring(cursor, end), cursor, end));
      cursor = end;
    }
    return new ParsedCode(value, true, "", segments);
  }

  /** @param raw 原文 @param reason 中文原因 @return 失败结果 */
  private static ParsedCode failed(String raw, String reason) {
    return new ParsedCode(raw == null ? "" : raw, false, PARSE_ERROR + "：" + reason,
        java.util.Collections.emptyList());
  }

  /**
   * @param parsed 解析结果
   * @return 拼接的「1-1-2-2-3」分段文本，失败时返回错误文本
   */
  public static String describe(ParsedCode parsed) {
    Objects.requireNonNull(parsed, "parsed 不能为空");
    return parsed.toString();
  }
}
