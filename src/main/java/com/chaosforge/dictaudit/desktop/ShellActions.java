package com.chaosforge.dictaudit.desktop;

import java.time.Instant;

/**
 * 桌面壳的可注入动作：托盘只负责转发，不含取数 / 体检 / 提交的业务逻辑。
 *
 * <p>这样桌面壳与 ingest / audit / submit 等包之间只有回调契约，不产生编译期硬依赖。
 */
public interface ShellActions {

  /** 托盘菜单「拉本院字典」。 */
  void pullHospitalDict();

  /** 托盘菜单「打开工作台」。 */
  void openWorkbench();

  /** 托盘菜单「立即体检」，也是降级模式下启动即执行的动作。 */
  void runCheckup();

  /** @return 待人工确认条数，显示在状态区 */
  int pendingConfirmations();

  /** @return 上次体检时间，显示在状态区 */
  Instant lastCheckup();

  /** 无桌面环境降级时的额外动作（如启动目录监听），默认空实现。 */
  default void onDegraded() {}

  /** 托盘菜单「退出」，默认空实现。 */
  default void exit() {}

  /** 测试与默认装配用的空实现适配器，按需覆盖。 */
  class Adapter implements ShellActions {
    @Override
    public void pullHospitalDict() {}

    @Override
    public void openWorkbench() {}

    @Override
    public void runCheckup() {}

    @Override
    public int pendingConfirmations() {
      return 0;
    }

    @Override
    public Instant lastCheckup() {
      return null;
    }
  }
}
