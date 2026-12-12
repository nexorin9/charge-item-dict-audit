package com.chaosforge.dictaudit.io;

/**
 * 名称归一：去空白、全半角折叠、标点归一、别名折叠。
 *
 * <p>归一串只用于「是不是同一件事」的比较，原始名称始终保留（{@code ChargeItem.rawName}），
 * 因此归一不会丢掉原文里的生僻字与写法差异。
 *
 * <p>括号内的补充说明（如「普通门诊」）<b>保留</b>——「一般诊察费」与「一般诊察费（普通门诊）」
 * 确实是两件事，剥掉限定会把它们误判成重复。真正要比的是「写法不同」，
 * 靠全半角与空白折叠解决就够了。
 *
 * <p>注意：这里刻意<b>不用</b> {@code java.text.Normalizer} 的 NFKC 兼容分解——
 * 那会把「㍿」「㎡」之类的兼容字符一并拆掉，也会动到生僻字。全半角与标点折叠按字符显式映射，
 * 影响面可控。
 */
public final class NameNormalizer {

  private NameNormalizer() {}

  /**
   * @param raw 原始名称，可为 null
   * @return 归一后的名称；入参为 null 或全空白时返回空串
   */
  public static String normalize(String raw) {
    if (raw == null) {
      return "";
    }
    StringBuilder sb = new StringBuilder(raw.length());
    for (int i = 0; i < raw.length(); i++) {
      char ch = raw.charAt(i);
      if (isWhitespace(ch)) {
        continue;
      }
      sb.append(foldWidth(ch));
    }
    return sb.toString();
  }

  /**
   * @param raw 原始名称
   * @return 归一后的名称（别名折叠的辅助方法）
   */
  public static String normalizeAlias(String raw) {
    return normalize(raw);
  }

  private static boolean isWhitespace(char ch) {
    return ch == ' ' || ch == '\t' || ch == '　' || ch == '\n' || ch == '\r' || ch == '\f'
        || Character.isSpaceChar(ch);
  }

  /**
   * 全角 ASCII → 半角；常用中文标点 → 半角标点。
   *
   * <p>汉字与生僻字不在映射范围内，原样保留。
   */
  private static char foldWidth(char ch) {
    // 全角 ASCII（U+FF01～U+FF5E）统一折半角，偏移量固定为 0xFEE0
    if (ch >= '！' && ch <= '～') {
      return (char) (ch - 0xFEE0);
    }
    switch (ch) {
      case '，':
        return ',';
      case '。':
        return '.';
      case '、':
        return ',';
      case '；':
        return ';';
      case '：':
        return ':';
      case '！':
        return '!';
      case '？':
        return '?';
      case '（':
        return '(';
      case '）':
        return ')';
      case '【':
        return '[';
      case '】':
        return ']';
      case '—':
        return '-';
      case '－':
        return '-';
      default:
        return ch;
    }
  }
}
