package com.chaosforge.dictaudit.model;

/**
 * 收费项目状态。目录里查不到的取值一律落 {@link #UNKNOWN}，不猜、不默认成启用。
 */
public enum Status {
  /** 启用中。 */
  ACTIVE("启用"),
  /** 已停用。 */
  DISABLED("停用"),
  /** 状态不可判定（导出里没写、写了不认识的值）。 */
  UNKNOWN("未知");

  private final String label;

  Status(String label) {
    this.label = label;
  }

  /** @return 中文标签 */
  public String label() {
    return label;
  }

  /**
   * @param raw 导出里的原始状态文本，可为 null
   * @return 状态枚举；空值与不认识的值一律返回 {@link #UNKNOWN}
   */
  public static Status parse(String raw) {
    if (raw == null) {
      return UNKNOWN;
    }
    String value = raw.trim();
    if (value.isEmpty()) {
      return UNKNOWN;
    }
    switch (value) {
      case "启用":
      case "有效":
      case "在用":
      case "正常":
      case "active":
      case "ACTIVE":
      case "1":
        return ACTIVE;
      case "停用":
      case "作废":
      case "失效":
      case "无效":
      case "disabled":
      case "DISABLED":
      case "0":
        return DISABLED;
      default:
        return UNKNOWN;
    }
  }
}
