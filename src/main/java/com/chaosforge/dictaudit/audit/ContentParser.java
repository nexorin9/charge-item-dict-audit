package com.chaosforge.dictaudit.audit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 项目内涵三词解析：含 / 包括 / 不含。
 *
 * <p>保留原文与每个词条的字符区间（起止均为「起包含、止不包含」的 Java 字符串下标），
 * 供导出时回指原文核对。没有出现这三个词时标 {@code not_declared}——
 * 不把「按床日计费」这类计费说明误当成内涵声明。
 *
 * <p>「不含」优先于「含」匹配，避免把「不含」里的「含」重复算成一条声明。
 */
public final class ContentParser {

  /** 无三词声明时的标记。 */
  public static final String NOT_DECLARED = "not_declared";

  /** 一条声明。 */
  public static final class Declaration {
    private final String keyword;
    private final String text;
    private final int start;
    private final int end;

    Declaration(String keyword, String text, int start, int end) {
      this.keyword = keyword;
      this.text = text;
      this.start = start;
      this.end = end;
    }

    public String keyword() { return keyword; }
    public String text() { return text; }
    public int start() { return start; }
    public int end() { return end; }

    @Override
    public String toString() { return keyword + "：" + text + "[" + start + "," + end + ")"; }
  }

  /** 解析结果。 */
  public static final class ContentParseResult {
    private final String original;
    private final List<Declaration> declarations;
    private final boolean notDeclared;

    ContentParseResult(String original, List<Declaration> declarations) {
      this.original = original;
      this.declarations = Collections.unmodifiableList(new ArrayList<>(declarations));
      this.notDeclared = declarations.isEmpty();
    }

    public String original() { return original; }
    public List<Declaration> declarations() { return declarations; }
    public boolean notDeclared() { return notDeclared; }
    public int size() { return declarations.size(); }

    /** @return 三词声明的状态标记：not_declared 或 declared */
    public String status() { return notDeclared ? NOT_DECLARED : "declared"; }

    /** @param keyword 含 / 包括 / 不含 @return 该关键词的声明条数 */
    public int count(String keyword) {
      int count = 0;
      for (Declaration declaration : declarations) {
        if (declaration.keyword().equals(keyword)) {
          count++;
        }
      }
      return count;
    }

    /** @param index 序号 @return 对应声明，越界返回 null */
    public Declaration get(int index) {
      return index >= 0 && index < declarations.size() ? declarations.get(index) : null;
    }
  }

  private ContentParser() {}

  /**
   * @param content 项目内涵原文，可为 null
   * @return 解析结果；无三词时 {@link ContentParseResult#notDeclared()} 为 true
   */
  public static ContentParseResult parse(String content) {
    String original = content == null ? "" : content;
    List<Declaration> found = new ArrayList<>();
    int i = 0;
    while (i < original.length()) {
      String keyword = null;
      int endOfKeyword = i;
      if (original.startsWith("不含", i)) {
        keyword = "不含";
        endOfKeyword = i + 2;
      } else if (original.startsWith("包括", i)) {
        keyword = "包括";
        endOfKeyword = i + 2;
      } else if (original.charAt(i) == '含' && (i == 0 || original.charAt(i - 1) != '不')) {
        keyword = "含";
        endOfKeyword = i + 1;
      }
      if (keyword == null) {
        i++;
        continue;
      }
      found.add(new Declaration(keyword, original.substring(i, endOfKeyword), i, endOfKeyword));
      i = endOfKeyword;
    }

    // 每条声明的正文取到下一个关键词之前，去掉尾部标点与空白；区间同步收窄。
    List<Declaration> resolved = new ArrayList<>(found.size());
    for (int n = 0; n < found.size(); n++) {
      Declaration current = found.get(n);
      int limit = n + 1 < found.size() ? found.get(n + 1).start() : original.length();
      int end = limit;
      while (end > current.end()) {
        char c = original.charAt(end - 1);
        if (Character.isWhitespace(c) || isTrailingPunctuation(c)) {
          end--;
        } else {
          break;
        }
      }
      resolved.add(new Declaration(current.keyword(),
          original.substring(current.start(), end), current.start(), end));
    }
    return new ContentParseResult(original, resolved);
  }

  private static boolean isTrailingPunctuation(char c) {
    return c == '，' || c == ',' || c == '；' || c == ';' || c == '。' || c == '、';
  }
}
