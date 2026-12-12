package com.chaosforge.dictaudit.submit;

import com.chaosforge.dictaudit.model.Action;
import com.chaosforge.dictaudit.model.ReviewStatus;
import java.time.Instant;
import java.util.Objects;

/** 字典调整单（spec.md §2 出站字段，与界面/导出共用一份契约）。 */
public final class ChangeOrder {
  private final String batchId;
  private final String changeRef;
  private final String code;
  private final String codeKeep;
  private final Action action;
  private final String targetCode;
  private final String basisRule;
  private final String basisSource;
  private final String sourceFile;
  private final int sourceRow;
  private final boolean operatorConfirmed;
  private final Instant submittedAt;
  private final ReviewStatus status;

  public ChangeOrder(String batchId, String changeRef, String code, String codeKeep, Action action,
                     String targetCode, String basisRule, String basisSource, String sourceFile,
                     int sourceRow, boolean operatorConfirmed, Instant submittedAt, ReviewStatus status) {
    this.batchId = Objects.requireNonNull(batchId, "batchId 不能为空");
    this.changeRef = changeRef == null ? "" : changeRef;
    this.code = Objects.requireNonNull(code, "code 不能为空");
    this.codeKeep = codeKeep;
    this.action = Objects.requireNonNull(action, "action 不能为空");
    this.targetCode = targetCode;
    this.basisRule = basisRule == null ? "" : basisRule;
    this.basisSource = basisSource == null ? "" : basisSource;
    this.sourceFile = sourceFile == null ? "" : sourceFile;
    this.sourceRow = sourceRow;
    this.operatorConfirmed = operatorConfirmed;
    this.submittedAt = submittedAt;
    this.status = status == null ? ReviewStatus.DRAFT : status;
  }

  public String batchId() { return batchId; }
  public String changeRef() { return changeRef; }
  public String code() { return code; }
  public String codeKeep() { return codeKeep; }
  public Action action() { return action; }
  public String targetCode() { return targetCode == null ? "" : targetCode; }
  public String basisRule() { return basisRule; }
  public String basisSource() { return basisSource; }
  public String sourceFile() { return sourceFile; }
  public int sourceRow() { return sourceRow; }
  public boolean operatorConfirmed() { return operatorConfirmed; }
  public Instant submittedAt() { return submittedAt; }
  public ReviewStatus status() { return status; }

  /** @return 状态迁移后的新单（不修改原单，非法跳转抛错） */
  public ChangeOrder transitionTo(ReviewStatus target) {
    if (!status.canTransitionTo(target)) {
      throw new IllegalStateException(
          "非法状态跳转：" + status.code() + " → " + target.code() + "（本产品只到 pending_review，E-SUBMIT-STATE）");
    }
    return new ChangeOrder(batchId, changeRef, code, codeKeep, action, targetCode, basisRule,
        basisSource, sourceFile, sourceRow, operatorConfirmed, submittedAt, target);
  }

  public ChangeOrder withConfirmation(boolean confirmed, Instant at) {
    return new ChangeOrder(batchId, changeRef, code, codeKeep, action, targetCode, basisRule,
        basisSource, sourceFile, sourceRow, confirmed, at, status);
  }
}
