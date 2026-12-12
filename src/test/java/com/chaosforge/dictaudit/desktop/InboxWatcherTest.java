package com.chaosforge.dictaudit.desktop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** 收件箱监听：落地触发一次、半写文件等待稳定、启动即体检、每日增量。 */
class InboxWatcherTest {

  @Test
  @Timeout(10)
  @DisplayName("真实 WatchService：文件落地触发一次体检，且不重复触发")
  void fileLandsTriggersExactlyOnce(@TempDir Path temp) throws Exception {
    Path inbox = temp.resolve("inbox");
    Files.createDirectories(inbox);
    AtomicInteger calls = new AtomicInteger();
    CountDownLatch latch = new CountDownLatch(1);
    InboxWatcher watcher =
        new InboxWatcher(
            inbox,
            path -> {
              calls.incrementAndGet();
              latch.countDown();
            },
            path -> {},
            120L,
            LocalTime.of(2, 0));
    watcher.start();
    try {
      Files.write(inbox.resolve("a.xlsx"), "内容".getBytes(StandardCharsets.UTF_8));
      assertTrue(latch.await(5, TimeUnit.SECONDS), "文件落地后应在限定时间内触发一次体检");
      Thread.sleep(500); // 再观察数轮采样，确认不重复触发
      assertEquals(1, calls.get(), "同一文件只能触发一次");
      assertEquals(1, watcher.triggerCount());
      assertEquals(1, watcher.processedCount());
    } finally {
      watcher.close();
    }
    assertFalse(watcher.isRunning());
  }

  @Test
  @Timeout(10)
  @DisplayName("稳定期判定：文件大小连续两次采样不变才触发，半写文件先等待")
  void waitsForStableFileSize(@TempDir Path temp) throws Exception {
    Path inbox = temp.resolve("inbox");
    Files.createDirectories(inbox);
    AtomicInteger calls = new AtomicInteger();
    InboxWatcher watcher =
        new InboxWatcher(
            inbox,
            path -> calls.incrementAndGet(),
            path -> {},
            10L,
            LocalTime.of(2, 0));
    Path file = inbox.resolve("b.xlsx");
    Files.write(file, "12345".getBytes(StandardCharsets.UTF_8));

    watcher.pollOnce(); // 第一次采样：新文件只记录大小
    assertEquals(0, calls.get());
    Files.writeString(file, "1234567890"); // 模拟仍在写入：大小变化
    watcher.pollOnce(); // 第二次采样：大小不同，更新基准但不触发
    assertEquals(0, calls.get());
    watcher.pollOnce(); // 第三次采样：大小与基准一致，判为写完
    assertEquals(1, calls.get());
    watcher.pollOnce();
    assertEquals(1, calls.get(), "已处理文件再次轮询不得重复触发");
    watcher.close();
  }

  @Test
  @Timeout(10)
  @DisplayName("启动即体检：启动时目录里已有的未处理文件会被纳入判定")
  void startupChecksExistingFiles(@TempDir Path temp) throws Exception {
    Path inbox = temp.resolve("inbox");
    Files.createDirectories(inbox);
    Files.writeString(inbox.resolve("existing.csv"), "code,name\n");
    AtomicInteger calls = new AtomicInteger();
    CountDownLatch latch = new CountDownLatch(1);
    InboxWatcher watcher =
        new InboxWatcher(
            inbox,
            path -> {
              calls.incrementAndGet();
              latch.countDown();
            },
            path -> {},
            100L,
            LocalTime.of(2, 0));
    watcher.start();
    try {
      assertTrue(latch.await(5, TimeUnit.SECONDS), "启动后应体检目录里已有的未处理文件");
      assertEquals(1, calls.get());
    } finally {
      watcher.close();
    }
  }

  @Test
  @DisplayName("每日增量钩子：复用注入的回调，可立即手动触发")
  void dailyIncrementUsesInjectedCallback(@TempDir Path temp) {
    Path inbox = temp.resolve("inbox");
    AtomicInteger daily = new AtomicInteger();
    InboxWatcher watcher =
        new InboxWatcher(inbox, path -> {}, path -> daily.incrementAndGet());
    watcher.runDailyIncrement();
    watcher.runDailyIncrement();
    assertEquals(2, daily.get());
    assertEquals(2, watcher.dailyCount());
    watcher.close();
  }
}
