package com.chaosforge.dictaudit.desktop;

import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 字典投递目录监听（dict-inbox/）：文件落地即触发一次体检。
 *
 * <p>三点防误触发：
 * <ol>
 *   <li>稳定期判定：文件大小连续两次采样不变才认为写完，避免读到半写文件；</li>
 *   <li>同一文件只触发一次：按规范化绝对路径去重，已处理文件不再触发（改写也不重复）；</li>
 *   <li>启动即体检：启动后把目录里已有文件纳入待判定集合，不漏未处理批次。</li>
 * </ol>
 *
 * <p>另有每日增量钩子：每天固定时刻对目录做一次增量扫描，复用可注入的 {@link IncrementalHook}。
 * 所有动作都通过回调注入，监听类本身不依赖取数 / 体检模块。
 */
public final class InboxWatcher implements AutoCloseable {

  /** 文件落地后的体检回调。 */
  @FunctionalInterface
  public interface CheckupTrigger {
    void onFile(Path file);
  }

  /** 每日增量回调。 */
  @FunctionalInterface
  public interface IncrementalHook {
    void onDailyIncrement(Path inbox);
  }

  private final Path inbox;
  private final CheckupTrigger trigger;
  private final IncrementalHook incremental;
  private final long pollIntervalMs;
  private final LocalTime dailyAt;
  private final Map<Path, Long> pending = new HashMap<>();
  private final Set<String> processed = new HashSet<>();
  private final AtomicInteger triggerCount = new AtomicInteger();
  private final AtomicInteger failureCount = new AtomicInteger();
  private final AtomicInteger dailyCount = new AtomicInteger();
  private volatile boolean running;
  private volatile String lastError = "";

  private WatchService watchService;
  private Thread worker;
  private ScheduledExecutorService scheduler;

  public InboxWatcher(Path inbox, CheckupTrigger trigger) {
    this(inbox, trigger, path -> {}, 120L, LocalTime.of(2, 0));
  }

  public InboxWatcher(Path inbox, CheckupTrigger trigger, IncrementalHook incremental) {
    this(inbox, trigger, incremental, 120L, LocalTime.of(2, 0));
  }

  /**
   * @param pollIntervalMs 采样间隔（毫秒），两次采样间文件大小不变即视为写完
   * @param dailyAt 每日增量时刻
   */
  public InboxWatcher(
      Path inbox,
      CheckupTrigger trigger,
      IncrementalHook incremental,
      long pollIntervalMs,
      LocalTime dailyAt) {
    this.inbox = Objects.requireNonNull(inbox, "inbox 不能为空").toAbsolutePath().normalize();
    this.trigger = Objects.requireNonNull(trigger, "CheckupTrigger 不能为空");
    this.incremental = Objects.requireNonNull(incremental, "IncrementalHook 不能为空");
    this.pollIntervalMs = Math.max(10L, pollIntervalMs);
    this.dailyAt = Objects.requireNonNull(dailyAt, "dailyAt 不能为空");
  }

  /** 启动监听：目录不存在则建，启动即体检未处理批次，并挂上每日增量定时器。 */
  public synchronized void start() {
    if (running) {
      return;
    }
    try {
      Files.createDirectories(inbox);
    } catch (IOException e) {
      throw new IllegalStateException("投递目录不可用：" + inbox, e);
    }
    running = true;
    try {
      watchService = FileSystems.getDefault().newWatchService();
      inbox.register(
          watchService,
          StandardWatchEventKinds.ENTRY_CREATE,
          StandardWatchEventKinds.ENTRY_MODIFY);
    } catch (IOException | RuntimeException e) {
      // 文件系统的 WatchService 不可用时降级为纯轮询，功能不丢。
      watchService = null;
      lastError = "WatchService 不可用，降级为轮询：" + e.getMessage();
    }
    worker =
        new Thread(this::loop, "dict-inbox-watcher") {
          {
            setDaemon(true);
          }
        };
    worker.start();
    scheduler =
        Executors.newSingleThreadScheduledExecutor(
            (ThreadFactory) runnable -> {
              Thread thread = new Thread(runnable, "dict-inbox-daily");
              thread.setDaemon(true);
              return thread;
            });
    long initialDelay = secondsUntil(dailyAt);
    scheduler.scheduleAtFixedRate(
        this::runDailyIncrementSafely, initialDelay, TimeUnit.DAYS.toSeconds(1), TimeUnit.SECONDS);
  }

  private void loop() {
    while (running) {
      try {
        if (watchService != null) {
          WatchKey key = watchService.poll(pollIntervalMs, TimeUnit.MILLISECONDS);
          if (key != null) {
            key.pollEvents(); // 事件只作唤醒，实际判定统一走 pollOnce，避免半写文件
            key.reset();
          }
        } else {
          Thread.sleep(pollIntervalMs);
        }
        pollOnce();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      } catch (ClosedWatchServiceException e) {
        break;
      } catch (RuntimeException e) {
        lastError = e.getMessage();
      }
    }
  }

  /**
   * 一轮判定：新文件先记下大小（本轮不触发），下一轮大小未变才触发体检。
   *
   * <p>公开此方法供测试以确定性方式驱动，不依赖真实等待时间。
   */
  public synchronized void pollOnce() {
    List<Path> current = scanFiles();
    Set<Path> newlySeen = new HashSet<>();
    for (Path path : current) {
      if (!processed.contains(key(path)) && !pending.containsKey(path)) {
        pending.put(path, sizeOrMinusOne(path));
        newlySeen.add(path); // 本轮只记录第一次采样，不参与稳定判定
      }
    }
    for (Path path : new ArrayList<>(pending.keySet())) {
      if (newlySeen.contains(path) || !pending.containsKey(path)) {
        continue;
      }
      long previous = pending.get(path);
      long now = sizeOrMinusOne(path);
      if (now < 0) {
        pending.remove(path); // 文件已移走，撤销待判定
        continue;
      }
      if (now == previous) {
        pending.remove(path);
        processed.add(key(path));
        triggerCount.incrementAndGet();
        try {
          trigger.onFile(path);
        } catch (RuntimeException e) {
          failureCount.incrementAndGet();
          lastError = "体检回调失败：" + e.getMessage();
        }
      } else {
        pending.put(path, now); // 仍在写入，以本轮大小为下一次采样基准
      }
    }
  }

  private List<Path> scanFiles() {
    if (!Files.isDirectory(inbox)) {
      return List.of();
    }
    List<Path> files = new ArrayList<>();
    try (var stream = Files.list(inbox)) {
      stream.filter(Files::isRegularFile).forEach(files::add);
    } catch (IOException e) {
      lastError = "目录扫描失败：" + e.getMessage();
    }
    return files;
  }

  private static long sizeOrMinusOne(Path path) {
    try {
      return Files.size(path);
    } catch (IOException e) {
      return -1L;
    }
  }

  private String key(Path path) {
    return path.toAbsolutePath().normalize().toString();
  }

  /** 立即执行一次每日增量（测试可直接调用，不必等到固定时刻）。 */
  public void runDailyIncrement() {
    dailyCount.incrementAndGet();
    incremental.onDailyIncrement(inbox);
  }

  private void runDailyIncrementSafely() {
    try {
      runDailyIncrement();
    } catch (RuntimeException e) {
      lastError = "每日增量失败：" + e.getMessage();
    }
  }

  private long secondsUntil(LocalTime target) {
    long seconds = Duration.between(LocalTime.now(), target).getSeconds();
    return seconds > 0 ? seconds : seconds + TimeUnit.DAYS.toSeconds(1);
  }

  public int triggerCount() {
    return triggerCount.get();
  }

  public int processedCount() {
    return processed.size();
  }

  public int failureCount() {
    return failureCount.get();
  }

  public int dailyCount() {
    return dailyCount.get();
  }

  public String lastError() {
    return lastError;
  }

  public boolean isRunning() {
    return running;
  }

  @Override
  public synchronized void close() {
    running = false;
    if (worker != null) {
      worker.interrupt();
      worker = null;
    }
    if (watchService != null) {
      try {
        watchService.close();
      } catch (IOException e) {
        lastError = "WatchService 关闭失败：" + e.getMessage();
      }
      watchService = null;
    }
    if (scheduler != null) {
      scheduler.shutdownNow();
      scheduler = null;
    }
  }
}
