package com.chaosforge.dictaudit.command;

import com.chaosforge.dictaudit.audit.AuditReport;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 命令之间的状态载体。
 *
 * <p>形态沿用「命令可串联」的做法：{@code execute} 接受上一条命令的状态，
 * 返回更新后的状态，底层的 Operation 与输入输出约定保持同一套。
 */
public final class CommandState {

  private AuditReport report;
  private final Map<String, Object> attributes = new LinkedHashMap<>();

  /** @return 体检产出（未跑体检时为 null） */
  public AuditReport report() {
    return report;
  }

  /**
   * @param value 体检产出
   * @return 本状态
   */
  public CommandState report(AuditReport value) {
    this.report = value;
    return this;
  }

  /**
   * @param key 属性名
   * @param value 属性值
   * @return 本状态
   */
  public CommandState put(String key, Object value) {
    attributes.put(key, value);
    return this;
  }

  /**
   * @param key 属性名
   * @return 属性值，不存在时返回 null
   */
  public Object get(String key) {
    return attributes.get(key);
  }

  /**
   * @param key 属性名
   * @return 属性值，不存在时返回默认值
   */
  public Object getOrDefault(String key, Object fallback) {
    return attributes.getOrDefault(key, fallback);
  }
}
