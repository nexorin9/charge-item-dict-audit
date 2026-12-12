package com.chaosforge.dictaudit.ingest;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 统一取数结果：条目 / 失败条目 / 警告 / 来源类型。
 *
 * <p>失败不静默丢数据——任何一行没进 items 都要在 failures 里能查到原因与行号。
 */
public final class IngestResult {

  private final List<ChargeItem> items;
  private final List<IngestFailure> failures;
  private final List<String> warnings;
  private final SourceKind sourceKind;

  public IngestResult(
      List<ChargeItem> items,
      List<IngestFailure> failures,
      List<String> warnings,
      SourceKind sourceKind) {
    this.items = Collections.unmodifiableList(new ArrayList<>(items));
    this.failures = Collections.unmodifiableList(new ArrayList<>(failures));
    this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
    this.sourceKind = Objects.requireNonNull(sourceKind, "sourceKind 不能为空");
  }

  public static IngestResult empty(SourceKind kind) {
    return new IngestResult(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), kind);
  }

  public List<ChargeItem> items() {
    return items;
  }

  public List<IngestFailure> failures() {
    return failures;
  }

  public List<String> warnings() {
    return warnings;
  }

  public SourceKind sourceKind() {
    return sourceKind;
  }

  /** 失败条目：行号 + 错误码 + 中文原因，失败行不静默跳过。 */
  public static final class IngestFailure {
    private final String sourceFile;
    private final int sourceRow;
    private final String errorCode;
    private final String reason;

    public IngestFailure(String sourceFile, int sourceRow, String errorCode, String reason) {
      this.sourceFile = sourceFile == null ? "" : sourceFile;
      this.sourceRow = sourceRow;
      this.errorCode = Objects.requireNonNull(errorCode, "errorCode 不能为空");
      this.reason = Objects.requireNonNull(reason, "reason 不能为空");
    }

    public String sourceFile() {
      return sourceFile;
    }

    public int sourceRow() {
      return sourceRow;
    }

    public String errorCode() {
      return errorCode;
    }

    public String reason() {
      return reason;
    }

    @Override
    public String toString() {
      return sourceFile + ":" + sourceRow + " " + errorCode + " " + reason;
    }
  }
}
