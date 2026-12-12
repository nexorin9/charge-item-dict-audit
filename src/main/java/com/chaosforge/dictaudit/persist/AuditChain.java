package com.chaosforge.dictaudit.persist;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 只增不改的审计链：每条记录都带上一条记录的 SHA-256 哈希，改一条即断链。
 *
 * <p>对外只暴露 {@link #append} 与三种 {@code queryBy...} 时间线查询，
 * 没有 update / delete 方法；{@link #verify()} 逐条重算哈希并指出被改动的序号（E-AUDIT-TAMPER）。
 *
 * <p>哈希输入用 0x1F 分隔，避免字段内容里带逗号/竖线时产生碰撞歧义。
 */
public final class AuditChain implements AutoCloseable {

  /** 链首的前置哈希（64 个 0）。 */
  public static final String GENESIS = "0".repeat(64);

  private static final String SEP = "\u001f";

  private final StateStore store;
  private final boolean ownsStore;

  /** 复用外部状态库（关闭审计链不会关掉库）。 */
  public AuditChain(StateStore store) {
    this.store = store;
    this.ownsStore = false;
  }

  /** 自建文件库。 */
  public AuditChain(Path dbFile) {
    this(new StateStore(dbFile), true);
  }

  /** 临时文件库，测试用。 */
  public AuditChain() {
    this(StateStore.inMemory(), true);
  }

  private AuditChain(StateStore store, boolean ownsStore) {
    this.store = store;
    this.ownsStore = ownsStore;
  }

  /** 内存库，测试用。 */
  public static AuditChain inMemory() {
    return new AuditChain(StateStore.inMemory(), true);
  }

  private Connection conn() {
    return store.connection();
  }

  // ---------------------------------------------------------------- 追加

  /**
   * 追加一条审计事件。
   *
   * @return 链上序号（自增，从 1 起）
   */
  public long append(String batchId, String code, String requestId, String event, String detail) {
    if (batchId == null || batchId.isEmpty()) {
      throw new IllegalArgumentException("batchId 不能为空：审计事件必须归属某个批次");
    }
    if (event == null || event.isEmpty()) {
      throw new IllegalArgumentException("event 不能为空：审计事件必须说明发生了什么");
    }
    try {
      conn().setAutoCommit(false);
      try {
        String prevHash = lastHash();
        long seq = nextSeq();
        String occurredAt = Instant.now().toString();
        String hash = computeHash(prevHash, seq, batchId, code, requestId, event, occurredAt, detail);
        try (PreparedStatement ps =
            conn().prepareStatement(
                "INSERT INTO audit_log(seq, batch_id, code, request_id, event, detail, occurred_at,"
                    + " prev_hash, hash) VALUES (?,?,?,?,?,?,?,?,?)")) {
          ps.setLong(1, seq);
          ps.setString(2, batchId);
          ps.setString(3, code);
          ps.setString(4, requestId);
          ps.setString(5, event);
          ps.setString(6, detail);
          ps.setString(7, occurredAt);
          ps.setString(8, prevHash);
          ps.setString(9, hash);
          ps.executeUpdate();
        }
        conn().commit();
        return seq;
      } catch (SQLException | RuntimeException e) {
        conn().rollback();
        throw e;
      } finally {
        conn().setAutoCommit(true);
      }
    } catch (SQLException e) {
      throw new IllegalStateException("审计链追加失败：" + e.getMessage(), e);
    }
  }

  private String lastHash() throws SQLException {
    try (PreparedStatement ps =
            conn().prepareStatement("SELECT hash FROM audit_log ORDER BY seq DESC LIMIT 1");
        ResultSet rs = ps.executeQuery()) {
      return rs.next() ? rs.getString(1) : GENESIS;
    }
  }

  private long nextSeq() throws SQLException {
    try (Statement statement = conn().createStatement();
        ResultSet rs = statement.executeQuery("SELECT COALESCE(MAX(seq), 0) + 1 FROM audit_log")) {
      return rs.next() ? rs.getLong(1) : 1L;
    }
  }

  // ---------------------------------------------------------------- 查询时间线

  /** @return 某批次的时间线（按序号升序） */
  public List<Entry> queryByBatch(String batchId) {
    return query("WHERE batch_id=? ORDER BY seq", ps -> ps.setString(1, batchId));
  }

  /** @return 某 code 的时间线（按序号升序） */
  public List<Entry> queryByCode(String code) {
    return query("WHERE code=? ORDER BY seq", ps -> ps.setString(1, code));
  }

  /** @return 某请求号的时间线（按序号升序） */
  public List<Entry> queryByRequestId(String requestId) {
    return query("WHERE request_id=? ORDER BY seq", ps -> ps.setString(1, requestId));
  }

  /**
   * 按批次 + code 反查时间线（不传的维度为 null 即不过滤）。
   *
   * <p>用于「这条结论为什么这么判」的全程回溯：取数 → 归一 → 体检 → 语义 → 勾选 → 提交。
   */
  public List<Entry> timeline(String batchId, String code) {
    if (batchId == null && code == null) {
      return query("ORDER BY seq", ps -> {});
    }
    if (batchId == null) {
      return queryByCode(code);
    }
    if (code == null) {
      return queryByBatch(batchId);
    }
    return query(
        "WHERE batch_id=? AND code=? ORDER BY seq",
        ps -> {
          ps.setString(1, batchId);
          ps.setString(2, code);
        });
  }

  @FunctionalInterface
  private interface Binder {
    void bind(PreparedStatement ps) throws SQLException;
  }

  private List<Entry> query(String suffix, Binder binder) {
    List<Entry> result = new ArrayList<>();
    String sql =
        "SELECT seq, batch_id, code, request_id, event, detail, occurred_at, prev_hash, hash"
            + " FROM audit_log "
            + suffix;
    try (PreparedStatement ps = conn().prepareStatement(sql)) {
      binder.bind(ps);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          result.add(
              new Entry(
                  rs.getLong(1),
                  rs.getString(2),
                  rs.getString(3),
                  rs.getString(4),
                  rs.getString(5),
                  rs.getString(6),
                  rs.getString(7),
                  rs.getString(8),
                  rs.getString(9)));
        }
      }
    } catch (SQLException e) {
      throw new IllegalStateException("审计链查询失败：" + e.getMessage(), e);
    }
    return result;
  }

  // ---------------------------------------------------------------- 校验

  /**
   * 从头重算整条链。
   *
   * <p>若某条的字段被改，它的重算哈希会与库中存的哈希不符，该序号即被标记；
   * 因为校验始终用「上一条当前存储的哈希」作为输入，改动不会污染后续条目的重算结果，
   * 因此能精确指出真正被动过的那条（而不是把后面全链都标红）。
   */
  public Verification verify() {
    List<Entry> entries = query("ORDER BY seq", ps -> {});
    Set<Long> tampered = new TreeSet<>();
    String previousStoredHash = GENESIS;
    for (Entry entry : entries) {
      if (!GENESIS.equals(entry.prevHash()) && !entry.prevHash().equals(previousStoredHash)) {
        tampered.add(entry.seq());
      }
      String expected =
          computeHash(
              entry.prevHash(),
              entry.seq(),
              entry.batchId(),
              entry.code(),
              entry.requestId(),
              entry.event(),
              entry.occurredAt(),
              entry.detail());
      if (!expected.equals(entry.hash())) {
        tampered.add(entry.seq());
      }
      previousStoredHash = entry.hash();
    }
    List<Long> ordered = List.copyOf(tampered);
    return new Verification(ordered.isEmpty(), ordered);
  }

  /** 校验结果：是否可信 + 被改动的序号列表。 */
  public record Verification(boolean ok, List<Long> tamperedSeqs) {
    public Verification {
      tamperedSeqs = List.copyOf(tamperedSeqs);
    }

    /** @return 中文结论，含 E-AUDIT-TAMPER 与具体序号 */
    public String message() {
      return ok
          ? "审计链校验通过"
          : "审计链哈希不一致：被改动的序号 " + tamperedSeqs + "（E-AUDIT-TAMPER）";
    }
  }

  /** 链上一条记录。 */
  public record Entry(
      long seq,
      String batchId,
      String code,
      String requestId,
      String event,
      String detail,
      String occurredAt,
      String prevHash,
      String hash) {}

  // ---------------------------------------------------------------- 哈希工具

  static String computeHash(
      String prevHash,
      long seq,
      String batchId,
      String code,
      String requestId,
      String event,
      String occurredAt,
      String detail) {
    String payload =
        String.join(
            SEP,
            nullToEmpty(prevHash),
            Long.toString(seq),
            nullToEmpty(batchId),
            nullToEmpty(code),
            nullToEmpty(requestId),
            nullToEmpty(event),
            nullToEmpty(occurredAt),
            nullToEmpty(detail));
    return sha256Hex(payload.getBytes(StandardCharsets.UTF_8));
  }

  private static String sha256Hex(byte[] bytes) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
      StringBuilder sb = new StringBuilder(digest.length * 2);
      for (byte b : digest) {
        sb.append(Character.forDigit((b >> 4) & 0xF, 16));
        sb.append(Character.forDigit(b & 0xF, 16));
      }
      return sb.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("运行环境缺少 SHA-256（E-AUDIT-TAMPER）", e);
    }
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  @Override
  public void close() {
    if (ownsStore) {
      store.close();
    }
  }
}
