package com.chaosforge.dictaudit.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 收费项目（目录条目）。四种取数形态必须产出同一内部结构，见 spec.md §2。
 *
 * <p>必填项缺失时不塞默认值，直接由 {@link Builder#build()} 抛错——
 * 目录体检的价值建立在「每条结论都指向真实的一行」上。
 */
public final class ChargeItem {

  private final String code;
  private final String name;
  private final String rawName;
  private final List<String> aliases;
  private final String parentCode;
  private final String categoryCode;
  private final String officialCode;
  private final String content;
  private final Status status;
  private final BigDecimal price;
  private final SourceRef source;

  private ChargeItem(Builder builder) {
    this.code = builder.code;
    this.name = builder.name;
    this.rawName = builder.rawName == null ? builder.name : builder.rawName;
    this.aliases = Collections.unmodifiableList(new ArrayList<>(builder.aliases));
    this.parentCode = builder.parentCode;
    this.categoryCode = builder.categoryCode;
    this.officialCode = builder.officialCode;
    this.content = builder.content;
    this.status = builder.status;
    this.price = builder.price;
    this.source = builder.source;
  }

  /** @return 收费项目码（权威 ID） */
  public String code() {
    return code;
  }

  /** @return 归一后的中文项目名称 */
  public String name() {
    return name;
  }

  /** @return 导出文件里的原始名称，未归一 */
  public String rawName() {
    return rawName;
  }

  /** @return 别名 / 院内俗称 */
  public List<String> aliases() {
    return aliases;
  }

  /** @return 上级项目码，可为 null */
  public String parentCode() {
    return parentCode;
  }

  /** @return 收费类别码，可为 null */
  public String categoryCode() {
    return categoryCode;
  }

  /** @return 官方 9 位项目编码，可为 null */
  public String officialCode() {
    return officialCode;
  }

  /** @return 项目内涵原文，可为 null */
  public String content() {
    return content;
  }

  /** @return 状态 */
  public Status status() {
    return status;
  }

  /** @return 价格，仅供分摊口径参考，不参与判定 */
  public BigDecimal price() {
    return price;
  }

  /** @return 原文锚点 */
  public SourceRef source() {
    return source;
  }

  public static Builder builder() {
    return new Builder();
  }

  /** {@link ChargeItem} 的构造器。 */
  public static final class Builder {
    private String code;
    private String name;
    private String rawName;
    private final List<String> aliases = new ArrayList<>();
    private String parentCode;
    private String categoryCode;
    private String officialCode;
    private String content;
    private Status status = Status.UNKNOWN;
    private BigDecimal price;
    private SourceRef source;

    public Builder code(String value) {
      this.code = value;
      return this;
    }

    public Builder name(String value) {
      this.name = value;
      return this;
    }

    public Builder rawName(String value) {
      this.rawName = value;
      return this;
    }

    public Builder aliases(List<String> value) {
      if (value != null) {
        for (String alias : value) {
          if (alias != null && !alias.trim().isEmpty()) {
            this.aliases.add(alias.trim());
          }
        }
      }
      return this;
    }

    public Builder alias(String value) {
      return aliases(Collections.singletonList(value));
    }

    public Builder parentCode(String value) {
      this.parentCode = blankToNull(value);
      return this;
    }

    public Builder categoryCode(String value) {
      this.categoryCode = blankToNull(value);
      return this;
    }

    public Builder officialCode(String value) {
      this.officialCode = blankToNull(value);
      return this;
    }

    public Builder content(String value) {
      this.content = blankToNull(value);
      return this;
    }

    public Builder status(Status value) {
      this.status = value == null ? Status.UNKNOWN : value;
      return this;
    }

    public Builder price(BigDecimal value) {
      this.price = value;
      return this;
    }

    public Builder source(SourceRef value) {
      this.source = value;
      return this;
    }

    /**
     * @return 构造好的条目
     * @throws IllegalArgumentException 必填项缺失时抛出，错误文案点名缺哪个字段
     */
    public ChargeItem build() {
      if (code == null || code.trim().isEmpty()) {
        throw new IllegalArgumentException("收费项目码(code)缺失：目录条目必须有权威编码");
      }
      if (name == null || name.trim().isEmpty()) {
        throw new IllegalArgumentException("项目名称(name)缺失：目录条目必须有名称");
      }
      if (source == null) {
        throw new IllegalArgumentException("原文锚点(source)缺失：每条条目必须能点回来源文件与行号");
      }
      return new ChargeItem(this);
    }
  }

  private static String blankToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
