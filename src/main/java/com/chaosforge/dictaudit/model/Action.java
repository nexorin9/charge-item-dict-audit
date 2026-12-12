package com.chaosforge.dictaudit.model;

/** 调整单动作四值（spec.md §2 出站字段）。 */
public enum Action {
  MERGE("merge"),
  RENAME("rename"),
  DISABLE("disable"),
  REPARENT("reparent");

  private final String code;

  Action(String code) {
    this.code = code;
  }

  public String code() {
    return code;
  }

  public static Action fromCode(String code) {
    if (code == null) {
      return null;
    }
    for (Action action : values()) {
      if (action.code.equalsIgnoreCase(code)) {
        return action;
      }
    }
    return null;
  }
}
