package com.chaosforge.dictaudit.submit;

import com.chaosforge.dictaudit.model.Selection;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 人工勾选服务：模型只出候选，勾选才算数。
 *
 * <p>勾选 / 取消勾选 / 批量勾选都带操作人与时间并写审计；已提交到 pending_review 的条目
 * 不允许本地撤回（只可由 HIS 侧驳回）。本接口刻意不提供任何自动勾选入口——语义判定
 * 没有可以绕过人工动作置位的方法。
 */
public final class SelectionService {

  private final AuditSink audit;
  private final Map<String, Selection> selections = new LinkedHashMap<>();
  private final Set<String> submittedCodes = new HashSet<>();

  public SelectionService() {
    this(AuditSink.NOOP);
  }

  public SelectionService(AuditSink audit) {
    this.audit = Objects.requireNonNull(audit, "audit 不能为空");
  }

  /** 人工勾选一条结论。 */
  public synchronized void select(String code, String operator, Instant at) {
    requireCode(code);
    requireOperator(operator);
    Instant when = at == null ? Instant.now() : at;
    selections.put(code, new Selection(code, true, operator, when));
    audit.append("SELECT", code,
        "人工勾选 operator=" + operator + " at=" + when + "（operator_confirmed=true）");
  }

  /** 取消勾选：已提交待审的条目不允许本地撤回。 */
  public synchronized void unselect(String code, String operator, Instant at) {
    requireCode(code);
    requireOperator(operator);
    if (submittedCodes.contains(code)) {
      throw new IllegalStateException(
          "E-SUBMIT-STATE：" + code + " 已提交至 pending_review，不允许本地撤回；"
              + "如需作废请由 HIS 侧驳回");
    }
    Instant when = at == null ? Instant.now() : at;
    selections.put(code, new Selection(code, false, operator, when));
    audit.append("UNSELECT", code,
        "人工取消勾选 operator=" + operator + " at=" + when + "（operator_confirmed=false）");
  }

  /** 批量勾选：逐条写审计，操作人与时间共用。 */
  public synchronized void selectBatch(Collection<String> codes, String operator, Instant at) {
    Objects.requireNonNull(codes, "codes 不能为空");
    for (String code : codes) {
      select(code, operator, at);
    }
  }

  /** @return 当前勾选状态；未操作过的条目默认未勾选 */
  public synchronized Selection get(String code) {
    requireCode(code);
    Selection current = selections.get(code);
    return current == null ? new Selection(code, false, null, null) : current;
  }

  public synchronized boolean isChecked(String code) {
    return get(code).checked();
  }

  public synchronized int checkedCount() {
    int count = 0;
    for (Selection selection : selections.values()) {
      if (selection.checked()) {
        count++;
      }
    }
    return count;
  }

  /** @return 勾选状态的只读快照 */
  public synchronized Map<String, Selection> snapshot() {
    return Collections.unmodifiableMap(new LinkedHashMap<>(selections));
  }

  /** 提交成功后登记：该条目进入 pending_review，本地不再允许撤回。 */
  public synchronized void markSubmitted(String code) {
    requireCode(code);
    submittedCodes.add(code);
  }

  public synchronized boolean isSubmitted(String code) {
    return submittedCodes.contains(code);
  }

  private static void requireCode(String code) {
    if (code == null || code.isBlank()) {
      throw new IllegalArgumentException("收费项目码不能为空");
    }
  }

  private static void requireOperator(String operator) {
    if (operator == null || operator.isBlank()) {
      throw new IllegalArgumentException("勾选人不能为空：人工确认必须记录 operator");
    }
  }
}
