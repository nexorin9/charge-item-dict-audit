package com.chaosforge.dictaudit.persist;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * 批次摘要（可观测）：条目数 / 命中数 / 拒判数 / 死信数 / 各阶段耗时 / 失败数 / 熔断次数。
 *
 * <p>摘要落在 {@code batches} 表（八表之一），按 batch_id 主键 upsert，重跑同批次只更新不新增，
 * 查询用 {@link #loadFrom(StateStore, String)}。每个数字都来自同一批次，避免跨批次口径混用。
 */
public final class BatchSummary {

  private final String batchId;
  private final String sourceFile;
  private final int itemCount;
  private final int hitCount;
  private final int rejectedCount;
  private final int deadLetterCount;
  private final int failureCount;
  private final int circuitBreakerCount;
  private final Map<BatchStage, Long> stageDurationsMs;
  private final Instant updatedAt;

  private BatchSummary(Builder builder) {
    this.batchId = Objects.requireNonNull(builder.batchId, "batchId 不能为空");
    this.sourceFile = builder.sourceFile;
    this.itemCount = builder.itemCount;
    this.hitCount = builder.hitCount;
    this.rejectedCount = builder.rejectedCount;
    this.deadLetterCount = builder.deadLetterCount;
    this.failureCount = builder.failureCount;
    this.circuitBreakerCount = builder.circuitBreakerCount;
    this.stageDurationsMs = Collections.unmodifiableMap(new EnumMap<>(builder.stageDurationsMs));
    this.updatedAt = builder.updatedAt == null ? Instant.now() : builder.updatedAt;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String batchId() {
    return batchId;
  }

  public String sourceFile() {
    return sourceFile;
  }

  public int itemCount() {
    return itemCount;
  }

  public int hitCount() {
    return hitCount;
  }

  public int rejectedCount() {
    return rejectedCount;
  }

  public int deadLetterCount() {
    return deadLetterCount;
  }

  public int failureCount() {
    return failureCount;
  }

  public int circuitBreakerCount() {
    return circuitBreakerCount;
  }

  /** @return 指定阶段耗时（毫秒）；未记录返回 0 */
  public long stageMs(BatchStage stage) {
    return stageDurationsMs.getOrDefault(stage, 0L);
  }

  /** @return 各阶段耗时的只读快照 */
  public Map<BatchStage, Long> stageDurationsMs() {
    return stageDurationsMs;
  }

  public Instant updatedAt() {
    return updatedAt;
  }

  // ---------------------------------------------------------------- 落库 / 查询

  /** 落库（同批次重跑覆盖原摘要）。 */
  public void saveTo(StateStore store) {
    String sql =
        "INSERT INTO batches(batch_id, source_file, stage, status, item_count, hit_count,"
            + " rejected_count, dead_letter_count, failure_count, circuit_breaker_count,"
            + " ingest_ms, normalize_ms, audit_ms, semantic_ms, selection_ms, submit_ms, done_ms,"
            + " created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"
            + " ON CONFLICT(batch_id) DO UPDATE SET source_file=excluded.source_file,"
            + " item_count=excluded.item_count, hit_count=excluded.hit_count,"
            + " rejected_count=excluded.rejected_count, dead_letter_count=excluded.dead_letter_count,"
            + " failure_count=excluded.failure_count,"
            + " circuit_breaker_count=excluded.circuit_breaker_count,"
            + " ingest_ms=excluded.ingest_ms, normalize_ms=excluded.normalize_ms,"
            + " audit_ms=excluded.audit_ms, semantic_ms=excluded.semantic_ms,"
            + " selection_ms=excluded.selection_ms, submit_ms=excluded.submit_ms,"
            + " done_ms=excluded.done_ms, updated_at=excluded.updated_at";
    try (PreparedStatement ps = store.connection().prepareStatement(sql)) {
      ps.setString(1, batchId);
      ps.setString(2, sourceFile);
      ps.setString(3, BatchStage.DONE.name());
      ps.setString(4, "SUMMARIZED");
      ps.setInt(5, itemCount);
      ps.setInt(6, hitCount);
      ps.setInt(7, rejectedCount);
      ps.setInt(8, deadLetterCount);
      ps.setInt(9, failureCount);
      ps.setInt(10, circuitBreakerCount);
      for (int i = 0; i < BatchStage.values().length; i++) {
        ps.setLong(11 + i, stageMs(BatchStage.values()[i]));
      }
      ps.setString(18, updatedAt.toString()); // created_at：仅首次插入生效
      ps.setString(19, updatedAt.toString());
      ps.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException("批次摘要落库失败：" + e.getMessage(), e);
    }
  }

  /** @return 从库里读回摘要；该批次没有摘要时返回 null（不编造空摘要） */
  public static BatchSummary loadFrom(StateStore store, String batchId) {
    String sql =
        "SELECT source_file, item_count, hit_count, rejected_count, dead_letter_count,"
            + " failure_count, circuit_breaker_count, ingest_ms, normalize_ms, audit_ms,"
            + " semantic_ms, selection_ms, submit_ms, done_ms, updated_at"
            + " FROM batches WHERE batch_id=?";
    try (PreparedStatement ps = store.connection().prepareStatement(sql)) {
      ps.setString(1, batchId);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) {
          return null;
        }
        Builder builder =
            builder()
                .batchId(batchId)
                .sourceFile(rs.getString(1))
                .itemCount(rs.getInt(2))
                .hitCount(rs.getInt(3))
                .rejectedCount(rs.getInt(4))
                .deadLetterCount(rs.getInt(5))
                .failureCount(rs.getInt(6))
                .circuitBreakerCount(rs.getInt(7));
        BatchStage[] stages = BatchStage.values();
        for (int i = 0; i < stages.length; i++) {
          builder.stageMs(stages[i], rs.getLong(8 + i));
        }
        String updated = rs.getString(8 + stages.length);
        if (updated != null) {
          builder.updatedAt(Instant.parse(updated));
        }
        return builder.build();
      }
    } catch (SQLException e) {
      throw new IllegalStateException("批次摘要查询失败：" + e.getMessage(), e);
    }
  }

  /** @return 一行中文摘要，供托盘状态区与日志共用 */
  public String displayText() {
    return String.format(
        "条目 %d / 命中 %d / 拒判 %d / 死信 %d / 失败 %d / 熔断 %d",
        itemCount, hitCount, rejectedCount, deadLetterCount, failureCount, circuitBreakerCount);
  }

  /** 构造器。 */
  public static final class Builder {
    private String batchId;
    private String sourceFile;
    private int itemCount;
    private int hitCount;
    private int rejectedCount;
    private int deadLetterCount;
    private int failureCount;
    private int circuitBreakerCount;
    private final Map<BatchStage, Long> stageDurationsMs = new EnumMap<>(BatchStage.class);
    private Instant updatedAt;

    public Builder batchId(String value) {
      this.batchId = value;
      return this;
    }

    public Builder sourceFile(String value) {
      this.sourceFile = value;
      return this;
    }

    public Builder itemCount(int value) {
      this.itemCount = value;
      return this;
    }

    public Builder hitCount(int value) {
      this.hitCount = value;
      return this;
    }

    public Builder rejectedCount(int value) {
      this.rejectedCount = value;
      return this;
    }

    public Builder deadLetterCount(int value) {
      this.deadLetterCount = value;
      return this;
    }

    public Builder failureCount(int value) {
      this.failureCount = value;
      return this;
    }

    public Builder circuitBreakerCount(int value) {
      this.circuitBreakerCount = value;
      return this;
    }

    public Builder stageMs(BatchStage stage, long value) {
      this.stageDurationsMs.put(stage, value);
      return this;
    }

    public Builder updatedAt(Instant value) {
      this.updatedAt = value;
      return this;
    }

    public BatchSummary build() {
      return new BatchSummary(this);
    }
  }
}
