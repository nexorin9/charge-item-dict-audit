package com.chaosforge.dictaudit.model;

/**
 * 判定四值。语义判定的输出只有这四种取值，禁答时落 {@link #UNKNOWN}，不硬猜。
 *
 * <p>本轮 Task 1 只产出确定性规则结论（R1 同码重复 → {@link #DUPLICATE}），
 * 其余三值的语义判定由后续任务承载。
 */
public enum Verdict {
  /** 重复：两条指的是同一件事。 */
  DUPLICATE("duplicate"),
  /** 包含：其中一条的项目内涵已包含另一条。 */
  CONTAINED("contained"),
  /** 无关：不是同一件事。 */
  UNRELATED("unrelated"),
  /** 不可判定：拒判，进人工队列，不推进任何状态。 */
  UNKNOWN("unknown");

  private final String code;

  Verdict(String code) {
    this.code = code;
  }

  /** @return 落盘与接口使用的短码 */
  public String code() {
    return code;
  }
}
