package com.chaosforge.dictaudit.model;

/**
 * 取数形态（来源类型）。四种形态必须产出同一内部结构，见 spec.md §5。
 *
 * <p>四种院内真实取数形态：HIS 字典服务正式接口、只读数据库视图、文件投递、省·市官方公开目录。
 */
public enum SourceKind {
  /** 取数形态一：院内 HIS 字典服务正式接口。 */
  HIS_API("his_api"),
  /** 取数形态二：只读数据库视图。 */
  JDBC_VIEW("jdbc_view"),
  /** 取数形态三：文件投递（HIS 导出的 xlsx / csv 价表）。 */
  FILE_DROP("file_drop"),
  /** 取数形态四：省·市官方公开目录。 */
  OFFICIAL_CATALOG("official_catalog");

  private final String code;

  SourceKind(String code) {
    this.code = code;
  }

  /** @return 落盘与接口使用的短码 */
  public String code() {
    return code;
  }

  /** @param code 短码 @return 对应枚举，未知取值返回 null（调用方需显式处理，不静默兜底） */
  public static SourceKind fromCode(String code) {
    if (code == null) {
      return null;
    }
    for (SourceKind kind : values()) {
      if (kind.code.equalsIgnoreCase(code)) {
        return kind;
      }
    }
    return null;
  }
}
