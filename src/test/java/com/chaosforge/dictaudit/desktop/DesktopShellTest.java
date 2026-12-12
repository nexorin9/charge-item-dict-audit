package com.chaosforge.dictaudit.desktop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 桌面壳：强制无桌面时降级不崩溃，且降级状态写明并触发启动即体检。 */
class DesktopShellTest {

  private static final class RecordingActions extends ShellActions.Adapter {
    final AtomicInteger checkups = new AtomicInteger();
    final AtomicInteger pulls = new AtomicInteger();
    final AtomicInteger workbench = new AtomicInteger();
    final AtomicInteger degraded = new AtomicInteger();
    final AtomicInteger exits = new AtomicInteger();

    @Override
    public void runCheckup() {
      checkups.incrementAndGet();
    }

    @Override
    public void pullHospitalDict() {
      pulls.incrementAndGet();
    }

    @Override
    public void openWorkbench() {
      workbench.incrementAndGet();
    }

    @Override
    public void onDegraded() {
      degraded.incrementAndGet();
    }

    @Override
    public void exit() {
      exits.incrementAndGet();
    }

    @Override
    public int pendingConfirmations() {
      return 3;
    }

    @Override
    public Instant lastCheckup() {
      return Instant.parse("2026-01-01T08:30:00Z");
    }
  }

  @Test
  @DisplayName("强制 headless：启动不崩溃，托盘不可用时写明降级状态")
  void headlessStartDoesNotCrash() {
    String previous = System.getProperty("java.awt.headless");
    System.setProperty("java.awt.headless", "true");
    try {
      RecordingActions actions = new RecordingActions();
      DesktopShell shell = new DesktopShell(actions);
      DesktopShell.Mode mode = shell.start();
      assertNotNull(mode, "启动必须返回运行模式，不能抛异常");
      assertNotNull(shell.statusText());
      assertTrue(shell.statusText().contains("待确认：3 条"));
      if (mode == DesktopShell.Mode.DEGRADED) {
        assertEquals(1, actions.checkups.get(), "降级时启动即体检一次");
        assertEquals(1, actions.degraded.get(), "降级回调应被调用");
        assertTrue(shell.statusText().contains("降级"));
        assertFalse(shell.degradeReason().isEmpty());
      }
      shell.stop();
    } finally {
      if (previous == null) {
        System.clearProperty("java.awt.headless");
      } else {
        System.setProperty("java.awt.headless", previous);
      }
    }
  }

  @Test
  @DisplayName("模拟无托盘：稳定进入降级模式，状态区含目录监听与启动即体检")
  void forcedNoTrayDegrades() {
    RecordingActions actions = new RecordingActions();
    DesktopShell shell = new DesktopShell(actions, true);
    assertEquals(DesktopShell.Mode.DEGRADED, shell.start());
    assertEquals(1, actions.checkups.get());
    assertEquals(1, actions.degraded.get());
    assertTrue(shell.statusText().contains("目录监听"));
    assertTrue(shell.statusText().contains("启动即体检"));
    assertTrue(shell.statusText().contains("上次体检：2026-01-01"));
    assertTrue(shell.statusText().contains("待确认：3 条"));
    assertFalse(shell.degradeReason().isEmpty());
    shell.stop();
  }

  @Test
  @DisplayName("动作回调为空：启动前直接报错，不静默构造空壳")
  void nullActionsRejected() {
    assertThrows(IllegalArgumentException.class, () -> new DesktopShell(null));
  }
}
