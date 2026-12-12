package com.chaosforge.dictaudit.submit;

/**
 * 写回侧审计出口（勾选、撤回、提交、死信重放都要留痕）。
 *
 * <p>具体审计链由状态库侧实现并注入，本模块只依赖这个窄接口，默认 NOOP 便于
 * 独立测试；不能因为审计实现缺失就跳过留痕的调用点。
 */
@FunctionalInterface
public interface AuditSink {

  /** 不写任何审计的实现（仅用于无状态库的单元测试）。 */
  AuditSink NOOP = (action, code, detail) -> {};

  /**
   * 追加一条审计。
   *
   * @param action 动作：SELECT / UNSELECT / SUBMIT_OK / SUBMIT_FAIL / DEAD_LETTER / REPLAY_OK / AUTH_STOP / SKIP
   * @param code 收费项目码（批次级动作可传批次号）
   * @param detail 可读细节（含操作人、时间、回执号或错误码）
   */
  void append(String action, String code, String detail);
}
