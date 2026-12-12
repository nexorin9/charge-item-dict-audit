package com.chaosforge.dictaudit.desktop;

import java.awt.AWTException;
import java.awt.GraphicsEnvironment;
import java.awt.HeadlessException;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 桌面壳：系统托盘常驻（图标 + 菜单 + 状态区），托盘不可用时优雅降级。
 *
 * <p>菜单固定四项：拉本院字典 / 打开工作台 / 立即体检 / 退出；状态区显示上次体检时间与待确认条数。
 * 无桌面环境（{@link HeadlessException}、{@link UnsupportedOperationException}、无 SystemTray）
 * 时不崩溃，降级为「目录监听 + 启动即体检」，并把降级原因写进 {@link #statusText()}。
 *
 * <p>所有业务动作都经 {@link ShellActions} 回调，托盘自身不依赖任何业务包。
 */
public final class DesktopShell {

  private static final DateTimeFormatter TIME_FORMAT =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

  /** 运行状态。 */
  public enum Mode {
    TRAY("系统托盘"),
    DEGRADED("无桌面降级");

    private final String label;

    Mode(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  private final ShellActions actions;
  private final boolean simulateNoTray;
  private final AtomicReference<Mode> mode = new AtomicReference<>();
  private final AtomicReference<String> statusText = new AtomicReference<>("未启动");
  private final AtomicReference<String> degradeReason = new AtomicReference<>("");

  private SystemTray systemTray;
  private TrayIcon trayIcon;

  /** 正常装配：优先使用系统托盘。 */
  public DesktopShell(ShellActions actions) {
    this(actions, false);
  }

  /**
   * @param simulateNoTray true 时强制走无桌面分支，供测试稳定验证降级行为
   */
  public DesktopShell(ShellActions actions, boolean simulateNoTray) {
    if (actions == null) {
      throw new IllegalArgumentException("ShellActions 不能为空：桌面壳必须注入动作回调");
    }
    this.actions = actions;
    this.simulateNoTray = simulateNoTray;
  }

  /** 启动：先尝试托盘，失败即降级。返回实际运行模式。 */
  public Mode start() {
    if (!simulateNoTray) {
      try {
        initTray();
        mode.set(Mode.TRAY);
        refreshStatus();
        return mode.get();
      } catch (AWTException | RuntimeException e) {
        // HeadlessException / UnsupportedOperationException 均为 RuntimeException 的子类。
        degrade(e);
      }
    } else {
      degrade(new HeadlessException("测试模拟无桌面环境"));
    }
    return mode.get();
  }

  private void initTray() throws AWTException {
    if (GraphicsEnvironment.isHeadless()) {
      throw new HeadlessException("当前 JVM 处于 headless 模式");
    }
    if (!SystemTray.isSupported()) {
      throw new UnsupportedOperationException("系统托盘不可用（SystemTray.isSupported=false）");
    }
    systemTray = SystemTray.getSystemTray();
    PopupMenu menu = new PopupMenu("收费项目字典查重");
    MenuItem statusItem = new MenuItem("");
    statusItem.setEnabled(false);
    menu.add(statusItem);
    menu.addSeparator();
    menu.add(item("拉本院字典", actions::pullHospitalDict));
    menu.add(item("打开工作台", actions::openWorkbench));
    menu.add(item("立即体检", actions::runCheckup));
    menu.addSeparator();
    menu.add(item("退出", actions::exit));
    trayIcon = new TrayIcon(createIcon(), "收费项目字典查重", menu);
    trayIcon.setImageAutoSize(true);
    systemTray.add(trayIcon);
    refreshStatus();
  }

  private static MenuItem item(String label, Runnable action) {
    MenuItem menuItem = new MenuItem(label);
    menuItem.addActionListener((ActionEvent e) -> action.run());
    return menuItem;
  }

  /** 用 16x16 位图生成图标，不依赖外部图片资源。 */
  private static Image createIcon() {
    BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
    java.awt.Graphics2D g = image.createGraphics();
    try {
      g.setColor(new java.awt.Color(0x1F, 0x6F, 0xEB));
      g.fillRoundRect(0, 0, 16, 16, 5, 5);
      g.setColor(java.awt.Color.WHITE);
      g.fillRect(4, 4, 8, 2);
      g.fillRect(4, 8, 8, 2);
      g.fillRect(4, 12, 5, 2);
    } finally {
      g.dispose();
    }
    return image;
  }

  private void degrade(Exception reason) {
    mode.set(Mode.DEGRADED);
    degradeReason.set(reason.getClass().getSimpleName() + "：" + nullToEmpty(reason.getMessage()));
    // 降级不是停机：启动即体检一次，并把目录监听的启动交给回调（由 InboxWatcher 承载）。
    try {
      actions.onDegraded();
      actions.runCheckup();
    } catch (RuntimeException e) {
      // 降级路径同样不崩溃：把回调异常转成状态文本，供界面/日志观察。
      degradeReason.set(degradeReason.get() + "；降级动作失败：" + e.getMessage());
    }
    refreshStatus();
  }

  /** 刷新状态区：上次体检时间 + 待确认条数。 */
  public void refreshStatus() {
    Instant last = actions.lastCheckup();
    String lastText = last == null ? "无" : TIME_FORMAT.format(last);
    int pending = actions.pendingConfirmations();
    String base = String.format("上次体检：%s ｜ 待确认：%d 条", lastText, pending);
    String text =
        mode.get() == Mode.DEGRADED
            ? "【已降级·目录监听 + 启动即体检】" + base + "（原因：" + degradeReason.get() + "）"
            : base;
    statusText.set(text);
    if (trayIcon != null) {
      trayIcon.setToolTip(text);
      PopupMenu menu = trayIcon.getPopupMenu();
      if (menu != null && menu.getItemCount() > 0) {
        menu.getItem(0).setLabel(text);
      }
    }
  }

  public Mode mode() {
    return mode.get();
  }

  /** @return 状态区文本（测试据此验证降级状态已被写明） */
  public String statusText() {
    return statusText.get();
  }

  /** @return 降级原因，正常托盘模式为空串 */
  public String degradeReason() {
    return degradeReason.get();
  }

  /** 退出前清理托盘图标。 */
  public void stop() {
    if (trayIcon != null && systemTray != null) {
      systemTray.remove(trayIcon);
      trayIcon = null;
      systemTray = null;
    }
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }
}
