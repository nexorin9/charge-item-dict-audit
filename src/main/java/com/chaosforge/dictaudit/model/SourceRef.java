package com.chaosforge.dictaudit.model;

import java.util.Objects;

/**
 * 原文锚点：一条结论必须能点回它来自哪份文件的哪一行。
 *
 * <p>这是本产品「可核对」的地基——人工复查与医保办抽查都靠这两个字段回到原始价表。
 */
public final class SourceRef {

  private final String sourceFile;
  private final int sourceRow;
  private final String sourceVersion;
  private final SourceKind sourceKind;

  public SourceRef(String sourceFile, int sourceRow, String sourceVersion, SourceKind sourceKind) {
    this.sourceFile = Objects.requireNonNull(sourceFile, "sourceFile 不能为空");
    if (sourceRow < 1) {
      throw new IllegalArgumentException("sourceRow 必须是 1 起的物理行号，实际为 " + sourceRow);
    }
    this.sourceRow = sourceRow;
    this.sourceVersion = sourceVersion == null ? "" : sourceVersion;
    this.sourceKind = Objects.requireNonNull(sourceKind, "sourceKind 不能为空");
  }

  /** @return 来源文件名 */
  public String sourceFile() {
    return sourceFile;
  }

  /** @return 物理行号（1 起，表内行序） */
  public int sourceRow() {
    return sourceRow;
  }

  /** @return 目录版本号，如 2024年版 */
  public String sourceVersion() {
    return sourceVersion;
  }

  /** @return 取数形态 */
  public SourceKind sourceKind() {
    return sourceKind;
  }

  @Override
  public boolean equals(Object other) {
    if (this == other) {
      return true;
    }
    if (!(other instanceof SourceRef)) {
      return false;
    }
    SourceRef that = (SourceRef) other;
    return sourceRow == that.sourceRow
        && sourceFile.equals(that.sourceFile)
        && sourceVersion.equals(that.sourceVersion)
        && sourceKind == that.sourceKind;
  }

  @Override
  public int hashCode() {
    return Objects.hash(sourceFile, sourceRow, sourceVersion, sourceKind);
  }

  @Override
  public String toString() {
    return sourceFile + ":" + sourceRow;
  }
}
