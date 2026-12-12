package com.chaosforge.dictaudit.model;

import java.time.Instant;

/** 人工勾选状态：operator_confirmed 仅人工勾选后为 true（任务 43）。 */
public final class Selection {
  private final String code;
  private final boolean checked;
  private final String operator;
  private final Instant checkedAt;

  public Selection(String code, boolean checked, String operator, Instant checkedAt) {
    this.code = code;
    this.checked = checked;
    this.operator = operator;
    this.checkedAt = checkedAt;
  }
  public String code() { return code; }
  public boolean checked() { return checked; }
  public String operator() { return operator; }
  public Instant checkedAt() { return checkedAt; }
}
