package com.chaosforge.dictaudit.io;

import com.chaosforge.dictaudit.model.ChargeItem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 取数结果：条目 + 失败条目 + 警告。
 *
 * <p>取数失败的行不会被悄悄丢掉——它们进 {@link #failures()}，带着错误码与中文原因，
 * 让「少了几行」这件事在体检表上一眼可见。
 */
public final class ReadResult {

  /** 一条取数失败的记录。 */
  public static final class Failure {
    private final int rowNumber;
    private final String errorCode;
    private final String message;

    public Failure(int rowNumber, String errorCode, String message) {
      this.rowNumber = rowNumber;
      this.errorCode = errorCode;
      this.message = message;
    }

    /** @return 物理行号（1 起） */
    public int rowNumber() {
      return rowNumber;
    }

    /** @return 错误码 */
    public String errorCode() {
      return errorCode;
    }

    /** @return 中文原因 */
    public String message() {
      return message;
    }
  }

  private final List<ChargeItem> items;
  private final List<Failure> failures;
  private final List<String> warnings;
  private final int headerRowNumber;
  private final String sourceVersion;

  public ReadResult(
      List<ChargeItem> items,
      List<Failure> failures,
      List<String> warnings,
      int headerRowNumber,
      String sourceVersion) {
    this.items = Collections.unmodifiableList(new ArrayList<>(items));
    this.failures = Collections.unmodifiableList(new ArrayList<>(failures));
    this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
    this.headerRowNumber = headerRowNumber;
    this.sourceVersion = sourceVersion == null ? "" : sourceVersion;
  }

  /** @return 解析成功的目录条目 */
  public List<ChargeItem> items() {
    return items;
  }

  /** @return 解析失败的行 */
  public List<Failure> failures() {
    return failures;
  }

  /** @return 警告（如多余表头行计数、疑似改名提示） */
  public List<String> warnings() {
    return warnings;
  }

  /** @return 识别到的表头所在物理行号 */
  public int headerRowNumber() {
    return headerRowNumber;
  }

  /** @return 目录版本号 */
  public String sourceVersion() {
    return sourceVersion;
  }
}
