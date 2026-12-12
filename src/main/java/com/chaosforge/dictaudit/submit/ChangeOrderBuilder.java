package com.chaosforge.dictaudit.submit;

import com.chaosforge.dictaudit.model.Action;
import com.chaosforge.dictaudit.model.ReviewStatus;
import com.chaosforge.dictaudit.model.Selection;
import com.chaosforge.dictaudit.rules.Finding;
import java.time.Instant;
import java.util.Objects;

/**
 * 调整单生成：把「人工勾选后的结论」拼成 spec.md §2 字段规范的 {@link ChangeOrder}。
 *
 * <p>确认边界是本类的硬约束：只有人工勾选（{@link Selection#checked()} 为 true 且有操作人）
 * 才能产出 {@code operator_confirmed=true} 的单；未勾选只能产草稿，提交时由
 * {@link #requireConfirmed(ChangeOrder)} 拒绝（E-SUBMIT-UNCONFIRMED）。模型结论没有
 * 自动勾选入口——本模块根本没有接收模型判定的自动置位方法。
 */
public final class ChangeOrderBuilder {

  private ChangeOrderBuilder() {}

  /** 一条待生成调整单的结论输入（字段与出站 body 一一对应）。 */
  public static final class Decision {
    private final String changeRef;
    private final String code;
    private final String codeKeep;
    private final Action action;
    private final String targetCode;
    private final String basisRule;
    private final String basisSource;
    private final String sourceFile;
    private final int sourceRow;

    public Decision(String changeRef, String code, String codeKeep, Action action,
                    String targetCode, String basisRule, String basisSource,
                    String sourceFile, int sourceRow) {
      this.changeRef = changeRef == null ? "" : changeRef;
      this.code = Objects.requireNonNull(code, "code 不能为空");
      this.codeKeep = codeKeep;
      this.action = Objects.requireNonNull(action, "action 不能为空");
      this.targetCode = targetCode;
      this.basisRule = Objects.requireNonNull(basisRule, "basisRule（规则 id）不能为空");
      this.basisSource = Objects.requireNonNull(basisSource, "basisSource（依据条款原文）不能为空");
      this.sourceFile = Objects.requireNonNull(sourceFile, "sourceFile 不能为空");
      if (sourceRow < 1) {
        throw new IllegalArgumentException("sourceRow 必须是 1 起的物理行号，实际为 " + sourceRow);
      }
      this.sourceRow = sourceRow;
    }

    /**
     * 从体检结论构造输入：依据条款取规则 id 与依据原文，原文锚点取来源文件与行号。
     *
     * @param finding 体检结论（必须带依据，否则构造时已由规则层拒绝）
     * @param action 人工选定的调整动作
     * @param targetCode 目标编码（merge/reparent 时必填，其余可空）
     * @param codeKeep 保留编码（merge 时保留哪一个）
     * @param changeRef 调整单业务参照号，空则自动生成
     */
    public static Decision fromFinding(Finding finding, Action action, String targetCode,
                                       String codeKeep, String changeRef) {
      Objects.requireNonNull(finding, "finding 不能为空");
      return new Decision(
          changeRef,
          finding.code(),
          codeKeep,
          action,
          targetCode,
          finding.basis().ruleId(),
          finding.basis().basisText(),
          finding.source().sourceFile(),
          finding.source().sourceRow());
    }

    public String changeRef() { return changeRef; }
    public String code() { return code; }
    public String codeKeep() { return codeKeep; }
    public Action action() { return action; }
    public String targetCode() { return targetCode; }
    public String basisRule() { return basisRule; }
    public String basisSource() { return basisSource; }
    public String sourceFile() { return sourceFile; }
    public int sourceRow() { return sourceRow; }
  }

  /**
   * 按人工勾选结论生成待提交调整单（草稿态，提交时再迁移到 pending_review）。
   *
   * @throws IllegalStateException 未勾选或勾选人缺失时拒绝，错误码 E-SUBMIT-UNCONFIRMED
   */
  public static ChangeOrder build(String batchId, Decision decision, Selection selection) {
    Objects.requireNonNull(batchId, "batchId 不能为空");
    Objects.requireNonNull(decision, "decision 不能为空");
    Objects.requireNonNull(selection, "selection 不能为空");
    if (!selection.checked() || selection.operator() == null || selection.operator().isBlank()) {
      throw new IllegalStateException(
          "E-SUBMIT-UNCONFIRMED：结论 " + decision.code() + " 未经人工勾选（缺勾选人或未勾选），不得生成可提交调整单");
    }
    return assemble(batchId, decision, true, selection.checkedAt(), ReviewStatus.DRAFT);
  }

  /**
   * 只构造草稿（operator_confirmed=false），用于表示尚未勾选的结论。
   *
   * <p>提交路径必须经过 {@link #build(String, Decision, Selection)} 或
   * {@link #requireConfirmed(ChangeOrder)}，草稿不允许外发。
   */
  public static ChangeOrder buildDraft(String batchId, Decision decision) {
    Objects.requireNonNull(batchId, "batchId 不能为空");
    Objects.requireNonNull(decision, "decision 不能为空");
    return assemble(batchId, decision, false, null, ReviewStatus.DRAFT);
  }

  /** 提交前闸门：未勾选的草稿一律拒绝，中文提示带错误码。 */
  public static void requireConfirmed(ChangeOrder order) {
    Objects.requireNonNull(order, "order 不能为空");
    if (!order.operatorConfirmed()) {
      throw new IllegalStateException(
          "E-SUBMIT-UNCONFIRMED：调整单 " + order.code() + " 的 operator_confirmed=false，"
              + "须人工勾选后再提交");
    }
  }

  /** 把未确认草稿按人工确认时间与操作人置位（只允许由勾选服务驱动的提交路径调用）。 */
  public static ChangeOrder confirm(ChangeOrder draft, String operator, Instant at) {
    Objects.requireNonNull(draft, "draft 不能为空");
    if (operator == null || operator.isBlank()) {
      throw new IllegalArgumentException("E-SUBMIT-UNCONFIRMED：勾选人不能为空");
    }
    return draft.withConfirmation(true, at == null ? Instant.now() : at);
  }

  private static ChangeOrder assemble(String batchId, Decision d, boolean confirmed,
                                      Instant at, ReviewStatus status) {
    String changeRef = d.changeRef().isBlank()
        ? batchId + "-" + d.code() + "-" + d.action().code()
        : d.changeRef();
    return new ChangeOrder(
        batchId, changeRef, d.code(), d.codeKeep(), d.action(), d.targetCode(),
        d.basisRule(), d.basisSource(), d.sourceFile(), d.sourceRow(),
        confirmed, at, status);
  }
}
