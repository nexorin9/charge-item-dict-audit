package com.chaosforge.dictaudit.model;

/**
 * 调整单业务状态机（spec.md §4.2）。
 *
 * <p>draft → pending_review → approved / rejected，本产品只到 pending_review，
 * 不得越过；非法跳转直接报错并记审计。
 */
public enum ReviewStatus {
  DRAFT("draft"),
  PENDING_REVIEW("pending_review"),
  APPROVED("approved"),
  REJECTED("rejected");

  private final String code;

  ReviewStatus(String code) {
    this.code = code;
  }

  public String code() {
    return code;
  }

  public static ReviewStatus fromCode(String code) {
    if (code == null) {
      return null;
    }
    for (ReviewStatus status : values()) {
      if (status.code.equalsIgnoreCase(code)) {
        return status;
      }
    }
    return null;
  }

  /** @return 是否允许从当前状态迁移到目标状态（本产品只产出到 pending_review） */
  public boolean canTransitionTo(ReviewStatus target) {
    if (target == null) {
      return false;
    }
    switch (this) {
      case DRAFT:
        return target == PENDING_REVIEW;
      case PENDING_REVIEW:
        return target == APPROVED || target == REJECTED;
      default:
        return false;
    }
  }
}
