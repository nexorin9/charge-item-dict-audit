package com.chaosforge.dictaudit.command;

import org.apache.commons.cli.Options;

/**
 * 命令契约：每个产品动作（体检 / 差异 / 依据 / 归并 / 提交）都是一个 Command，
 * 底层共用同一套 Operation 与同一套入口参数约定。
 *
 * <p>形态沿用「命令层 / 操作层分离」的做法：命令只管参数与产物落盘，
 * 真正的判定逻辑在 Operation 里，命令之间可以串联。
 */
public interface Command {

  /** @return 命令名（命令行里敲的那个词） */
  String getName();

  /** @return 一句话说明这个命令干什么 */
  String getDescription();

  /** @return 命令行用法 */
  String getUsage();

  /** @return 命令行选项 */
  Options getOptions();

  /**
   * 从 Java 命令行以参数数组调用。
   *
   * @param args 参数
   */
  void main(String[] args);

  /**
   * 执行命令，可从上一条命令的状态串联。
   *
   * @param inputState 上一条命令的状态，可为 null
   * @param args 参数
   * @return 更新后的状态
   * @throws Exception 出错时抛出
   */
  CommandState execute(CommandState inputState, String[] args) throws Exception;
}
