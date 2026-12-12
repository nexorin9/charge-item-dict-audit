package com.chaosforge.dictaudit.persist;

import com.chaosforge.dictaudit.model.Action;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.ReviewStatus;
import com.chaosforge.dictaudit.model.Selection;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.Status;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.submit.ChangeOrder;
import com.chaosforge.dictaudit.submit.Receipt;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * 本地状态库（SQLite，内网离线可用）：批次 / 条目 / 结论 / 勾选 / 调整单 / 回执 / 审计 / 死信。
 *
 * <p>八张业务表共用同一个库文件，另设 {@code schema_version} 做向前迁移：
 * 旧版库（如只有 7 张表、版本 1）打开时按 {@code CREATE TABLE IF NOT EXISTS} 幂等补齐缺失对象，
 * 再写入当前版本号；版本高于本程序能力时直接抛 E-DB-SCHEMA，不带着错版库往下跑。
 *
 * <p>{@code submit.ChangeOrder} / {@code submit.Receipt} 只做编译期弱依赖——本类只调用其只读 getter，
 * 不修改、不接管那两个包的职责。
 */
public final class StateStore implements AutoCloseable {

  /** 当前 schema 版本。版本 1 为旧库（缺 audit_log 等），本版本补齐八张表与索引。 */
  public static final int SCHEMA_VERSION = 2;

  private static final String[] TABLES = {
    "batches", "items", "findings", "selections",
    "change_orders", "receipts", "audit_log", "dead_letters"
  };

  private final String jdbcUrl;
  private final Connection connection;

  /** 按路径打开（文件不存在时自动建库）。 */
  public StateStore(Path dbFile) {
    this("jdbc:sqlite:" + dbFile.toAbsolutePath());
  }

  /** 临时文件库：测试用，不污染工作目录。 */
  public StateStore() {
    this(tempPath());
  }

  /** 内存库：测试用，进程退出即消失。 */
  public static StateStore inMemory() {
    return new StateStore("jdbc:sqlite::memory:");
  }

  private StateStore(String jdbcUrl) {
    this.jdbcUrl = jdbcUrl;
    try {
      Class.forName("org.sqlite.JDBC");
      this.connection = DriverManager.getConnection(jdbcUrl);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA foreign_keys = ON");
      }
      initializeSchema();
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException("sqlite-jdbc 驱动缺失（E-DB-SCHEMA）", e);
    } catch (SQLException e) {
      throw new IllegalStateException("状态库打开失败：" + jdbcUrl + "（E-DB-SCHEMA）", e);
    }
  }

  private static Path tempPath() {
    try {
      Path file = Files.createTempFile("dict-audit-state-", ".db");
      Files.deleteIfExists(file); // 让 SQLite 自己创建干净的库
      return file;
    } catch (Exception e) {
      throw new IllegalStateException("无法创建临时状态库（E-DB-SCHEMA）", e);
    }
  }

  /** 供同包的 AuditChain / BatchSummary 与测试复用底层连接。业务接口不暴露写库的 update/delete。 */
  Connection connection() {
    return connection;
  }

  /** @return JDBC URL，便于测试直连篡改以模拟审计链被改。 */
  public String jdbcUrl() {
    return jdbcUrl;
  }

  // ---------------------------------------------------------------- schema

  private void initializeSchema() throws SQLException {
    execute("CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL)");
    int version = readVersion();
    if (version > SCHEMA_VERSION) {
      throw new IllegalStateException(
          "状态库 schema 版本 " + version + " 高于本程序支持的 " + SCHEMA_VERSION + "，请升级程序（E-DB-SCHEMA）");
    }
    // 前向迁移：全部用 IF NOT EXISTS，旧库缺什么补什么，已在的表与数据原样保留。
    createCurrentSchema();
    ensureMigratedColumns();
    if (version != SCHEMA_VERSION) {
      setVersion(version, SCHEMA_VERSION);
    }
  }

  /**
   * 旧库的表可能缺当前版本新增的列（如 v1 的 batches 没有摘要列），逐列补齐。
   * SQLite 的 CREATE TABLE IF NOT EXISTS 不会改已存在的表，必须显式 ALTER。
   */
  private void ensureMigratedColumns() throws SQLException {
    addColumnsIfMissing(
        "batches",
        "source_file TEXT", "stage TEXT", "status TEXT",
        "item_count INTEGER NOT NULL DEFAULT 0", "hit_count INTEGER NOT NULL DEFAULT 0",
        "rejected_count INTEGER NOT NULL DEFAULT 0", "dead_letter_count INTEGER NOT NULL DEFAULT 0",
        "failure_count INTEGER NOT NULL DEFAULT 0", "circuit_breaker_count INTEGER NOT NULL DEFAULT 0",
        "ingest_ms INTEGER NOT NULL DEFAULT 0", "normalize_ms INTEGER NOT NULL DEFAULT 0",
        "audit_ms INTEGER NOT NULL DEFAULT 0", "semantic_ms INTEGER NOT NULL DEFAULT 0",
        "selection_ms INTEGER NOT NULL DEFAULT 0", "submit_ms INTEGER NOT NULL DEFAULT 0",
        "done_ms INTEGER NOT NULL DEFAULT 0", "created_at TEXT", "updated_at TEXT");
    addColumnsIfMissing("change_orders", "request_id TEXT");
  }

  private void addColumnsIfMissing(String table, String... definitions) throws SQLException {
    Set<String> existing = new java.util.HashSet<>();
    try (PreparedStatement ps =
            connection.prepareStatement("PRAGMA table_info(" + table + ")");
        ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        existing.add(rs.getString(2).toLowerCase(java.util.Locale.ROOT));
      }
    }
    for (String definition : definitions) {
      String name = definition.substring(0, definition.indexOf(' ')).toLowerCase(java.util.Locale.ROOT);
      if (!existing.contains(name)) {
        execute("ALTER TABLE " + table + " ADD COLUMN " + definition);
      }
    }
  }

  private int readVersion() throws SQLException {
    try (PreparedStatement ps = connection.prepareStatement("SELECT version FROM schema_version LIMIT 1");
        ResultSet rs = ps.executeQuery()) {
      return rs.next() ? rs.getInt(1) : 0;
    }
  }

  private void setVersion(int from, int to) throws SQLException {
    try (Statement statement = connection.createStatement()) {
      int changed = statement.executeUpdate("UPDATE schema_version SET version = " + to);
      if (changed == 0) {
        statement.executeUpdate("INSERT INTO schema_version(version) VALUES (" + to + ")");
      }
    }
  }

  private void createCurrentSchema() throws SQLException {
    String[] ddl = {
      // 批次：同时承载每条摘要的计数与阶段耗时（见 BatchSummary）
      "CREATE TABLE IF NOT EXISTS batches ("
          + "batch_id TEXT PRIMARY KEY, source_file TEXT, stage TEXT, status TEXT,"
          + "item_count INTEGER NOT NULL DEFAULT 0, hit_count INTEGER NOT NULL DEFAULT 0,"
          + "rejected_count INTEGER NOT NULL DEFAULT 0, dead_letter_count INTEGER NOT NULL DEFAULT 0,"
          + "failure_count INTEGER NOT NULL DEFAULT 0, circuit_breaker_count INTEGER NOT NULL DEFAULT 0,"
          + "ingest_ms INTEGER NOT NULL DEFAULT 0, normalize_ms INTEGER NOT NULL DEFAULT 0,"
          + "audit_ms INTEGER NOT NULL DEFAULT 0, semantic_ms INTEGER NOT NULL DEFAULT 0,"
          + "selection_ms INTEGER NOT NULL DEFAULT 0, submit_ms INTEGER NOT NULL DEFAULT 0,"
          + "done_ms INTEGER NOT NULL DEFAULT 0, created_at TEXT, updated_at TEXT)",
      // 条目：同一批次内 (code, source_file, source_row) 唯一，重复投递幂等
      "CREATE TABLE IF NOT EXISTS items ("
          + "item_id INTEGER PRIMARY KEY AUTOINCREMENT, batch_id TEXT NOT NULL, code TEXT NOT NULL,"
          + "name TEXT NOT NULL, raw_name TEXT, aliases TEXT, parent_code TEXT, category_code TEXT,"
          + "official_code TEXT, content TEXT, status TEXT, price TEXT, source_file TEXT,"
          + "source_row INTEGER, source_version TEXT, source_kind TEXT,"
          + "UNIQUE(batch_id, code, source_file, source_row))",
      // 结论：规则号 + 依据条款 + 原文行，三条一起存，支撑「按批次反查结论依据」
      "CREATE TABLE IF NOT EXISTS findings ("
          + "finding_id INTEGER PRIMARY KEY AUTOINCREMENT, batch_id TEXT NOT NULL, code TEXT NOT NULL,"
          + "name TEXT, verdict TEXT NOT NULL, basis_rule TEXT, basis_clause TEXT, basis_text TEXT,"
          + "empirical INTEGER NOT NULL DEFAULT 0, source_file TEXT, source_row INTEGER,"
          + "source_version TEXT, source_kind TEXT)",
      "CREATE TABLE IF NOT EXISTS selections ("
          + "batch_id TEXT NOT NULL, code TEXT NOT NULL, checked INTEGER NOT NULL,"
          + "operator TEXT, checked_at TEXT, PRIMARY KEY(batch_id, code))",
      "CREATE TABLE IF NOT EXISTS change_orders ("
          + "change_ref TEXT PRIMARY KEY, batch_id TEXT NOT NULL, code TEXT NOT NULL, code_keep TEXT,"
          + "action TEXT NOT NULL, target_code TEXT, basis_rule TEXT, basis_source TEXT,"
          + "source_file TEXT, source_row INTEGER, operator_confirmed INTEGER NOT NULL,"
          + "submitted_at TEXT, status TEXT, request_id TEXT)",
      "CREATE TABLE IF NOT EXISTS receipts ("
          + "receipt_no TEXT PRIMARY KEY, batch_id TEXT NOT NULL, change_ref TEXT, request_id TEXT,"
          + "status TEXT, review_url TEXT, accepted_at TEXT)",
      // 审计链：每条带前一条哈希，seq 即链上序号，只追加不更新
      "CREATE TABLE IF NOT EXISTS audit_log ("
          + "seq INTEGER PRIMARY KEY AUTOINCREMENT, batch_id TEXT NOT NULL, code TEXT,"
          + "request_id TEXT, event TEXT NOT NULL, detail TEXT, occurred_at TEXT NOT NULL,"
          + "prev_hash TEXT NOT NULL, hash TEXT NOT NULL)",
      "CREATE TABLE IF NOT EXISTS dead_letters ("
          + "id INTEGER PRIMARY KEY AUTOINCREMENT, batch_id TEXT NOT NULL, code TEXT, request_id TEXT,"
          + "error_code TEXT, reason TEXT, payload TEXT, created_at TEXT)"
    };
    String[] indexes = {
      "CREATE INDEX IF NOT EXISTS idx_items_batch ON items(batch_id)",
      "CREATE INDEX IF NOT EXISTS idx_items_code ON items(code)",
      "CREATE INDEX IF NOT EXISTS idx_findings_batch ON findings(batch_id)",
      "CREATE INDEX IF NOT EXISTS idx_findings_code ON findings(code)",
      "CREATE INDEX IF NOT EXISTS idx_selections_batch ON selections(batch_id)",
      "CREATE INDEX IF NOT EXISTS idx_selections_code ON selections(code)",
      "CREATE INDEX IF NOT EXISTS idx_change_orders_batch ON change_orders(batch_id)",
      "CREATE INDEX IF NOT EXISTS idx_change_orders_code ON change_orders(code)",
      "CREATE INDEX IF NOT EXISTS idx_change_orders_request ON change_orders(request_id)",
      "CREATE INDEX IF NOT EXISTS idx_receipts_batch ON receipts(batch_id)",
      "CREATE INDEX IF NOT EXISTS idx_receipts_request ON receipts(request_id)",
      "CREATE INDEX IF NOT EXISTS idx_audit_batch ON audit_log(batch_id)",
      "CREATE INDEX IF NOT EXISTS idx_audit_code ON audit_log(code)",
      "CREATE INDEX IF NOT EXISTS idx_audit_request ON audit_log(request_id)",
      "CREATE INDEX IF NOT EXISTS idx_dead_batch ON dead_letters(batch_id)",
      "CREATE INDEX IF NOT EXISTS idx_dead_request ON dead_letters(request_id)"
    };
    for (String sql : ddl) {
      execute(sql);
    }
    for (String sql : indexes) {
      execute(sql);
    }
  }

  /** @return 八张业务表是否全部存在（迁移验收用） */
  public boolean hasAllTables() {
    for (String table : TABLES) {
      try (PreparedStatement ps =
          connection.prepareStatement(
              "SELECT count(*) FROM sqlite_master WHERE type='table' AND name=?")) {
        ps.setString(1, table);
        try (ResultSet rs = ps.executeQuery()) {
          if (!rs.next() || rs.getInt(1) == 0) {
            return false;
          }
        }
      } catch (SQLException e) {
        throw new IllegalStateException("检查状态库表失败：" + table, e);
      }
    }
    return true;
  }

  /** @return 当前 schema 版本号 */
  public int schemaVersion() {
    try {
      return readVersion();
    } catch (SQLException e) {
      throw new IllegalStateException("读取 schema 版本失败", e);
    }
  }

  // ---------------------------------------------------------------- 写入

  /** 建批次（重复调用不覆盖已有状态）。 */
  public void createBatch(String batchId, String sourceFile) {
    execute(
        "INSERT OR IGNORE INTO batches(batch_id, source_file, stage, status, created_at, updated_at) "
            + "VALUES (?,?,?,?,?,?)",
        batchId, sourceFile, BatchStage.INGEST.name(), "RUNNING", now(), now());
  }

  /** 推进/回退阶段（断点续跑）。 */
  public void setStage(String batchId, BatchStage stage) {
    execute("UPDATE batches SET stage=?, updated_at=? WHERE batch_id=?", stage.name(), now(), batchId);
  }

  /** @return 批次当前阶段，未建批次返回 null（不静默兜底） */
  public BatchStage stage(String batchId) {
    return queryOne(
        "SELECT stage FROM batches WHERE batch_id=?",
        ps -> ps.setString(1, batchId),
        rs -> {
          String value = rs.getString(1);
          return value == null ? null : BatchStage.valueOf(value);
        });
  }

  /** 批量落条目；单条重复（同批次同码同行）自动忽略，重复投递不产生双份。 */
  public int appendItems(String batchId, List<ChargeItem> items) {
    return inTransaction(
        () -> {
          int written = 0;
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "INSERT OR IGNORE INTO items(batch_id, code, name, raw_name, aliases, parent_code,"
                      + " category_code, official_code, content, status, price, source_file, source_row,"
                      + " source_version, source_kind) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            for (ChargeItem item : items) {
              ps.setString(1, batchId);
              ps.setString(2, item.code());
              ps.setString(3, item.name());
              ps.setString(4, item.rawName());
              ps.setString(5, String.join("|", item.aliases()));
              ps.setString(6, item.parentCode());
              ps.setString(7, item.categoryCode());
              ps.setString(8, item.officialCode());
              ps.setString(9, item.content());
              ps.setString(10, item.status() == null ? Status.UNKNOWN.name() : item.status().name());
              ps.setString(11, item.price() == null ? null : item.price().toPlainString());
              ps.setString(12, item.source() == null ? null : item.source().sourceFile());
              ps.setObject(13, item.source() == null ? null : item.source().sourceRow());
              ps.setString(14, item.source() == null ? null : item.source().sourceVersion());
              ps.setString(
                  15,
                  item.source() == null || item.source().sourceKind() == null
                      ? null
                      : item.source().sourceKind().code());
              written += ps.executeUpdate();
            }
          }
          return written;
        });
  }

  /** 落一条结论。规则号、依据条款、原文行号三者一起落，缺一不可的约束由 Finding 本身保证。 */
  public void saveFinding(String batchId, Finding finding) {
    execute(
        "INSERT INTO findings(batch_id, code, name, verdict, basis_rule, basis_clause, basis_text,"
            + " empirical, source_file, source_row, source_version, source_kind) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
        batchId,
        finding.code(),
        finding.name(),
        finding.verdict().code(),
        finding.basis().ruleId(),
        finding.basis().basisClause(),
        finding.basis().basisText(),
        finding.basis().isEmpirical() ? 1 : 0,
        finding.source().sourceFile(),
        finding.source().sourceRow(),
        finding.source().sourceVersion(),
        finding.source().sourceKind().code());
  }

  /** 落人工勾选（同批次同码覆盖，勾选是可变的）。 */
  public void saveSelection(String batchId, Selection selection) {
    execute(
        "INSERT INTO selections(batch_id, code, checked, operator, checked_at) VALUES (?,?,?,?,?) "
            + "ON CONFLICT(batch_id, code) DO UPDATE SET checked=excluded.checked,"
            + " operator=excluded.operator, checked_at=excluded.checked_at",
        batchId,
        selection.code(),
        selection.checked() ? 1 : 0,
        selection.operator(),
        selection.checkedAt() == null ? null : selection.checkedAt().toString());
  }

  /** 落调整单；change_ref 为主键，重复提交同一单幂等覆盖。 */
  public void saveChangeOrder(ChangeOrder order) {
    execute(
        "INSERT INTO change_orders(change_ref, batch_id, code, code_keep, action, target_code,"
            + " basis_rule, basis_source, source_file, source_row, operator_confirmed, submitted_at,"
            + " status, request_id) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?) "
            + "ON CONFLICT(change_ref) DO UPDATE SET status=excluded.status,"
            + " operator_confirmed=excluded.operator_confirmed",
        order.changeRef(),
        order.batchId(),
        order.code(),
        order.codeKeep(),
        order.action() == null ? Action.MERGE.code() : order.action().code(),
        order.targetCode(),
        order.basisRule(),
        order.basisSource(),
        order.sourceFile(),
        order.sourceRow(),
        order.operatorConfirmed() ? 1 : 0,
        order.submittedAt() == null ? null : order.submittedAt().toString(),
        order.status() == null ? ReviewStatus.DRAFT.code() : order.status().code(),
        order.changeRef());
  }

  /** 落回执；receipt_no 主键，409 复用原回执号即覆盖原行。 */
  public void saveReceipt(String batchId, String requestId, Receipt receipt) {
    execute(
        "INSERT INTO receipts(receipt_no, batch_id, change_ref, request_id, status, review_url,"
            + " accepted_at) VALUES (?,?,?,?,?,?,?) ON CONFLICT(receipt_no) DO UPDATE SET"
            + " status=excluded.status, review_url=excluded.review_url,"
            + " accepted_at=excluded.accepted_at",
        receipt.receiptNo(),
        batchId,
        requestId,
        requestId,
        receipt.status(),
        receipt.reviewUrl(),
        receipt.acceptedAt() == null ? null : receipt.acceptedAt().toString());
  }

  /** 落死信：写回失败、不可修复的条目进这里，附可读原因。 */
  public void saveDeadLetter(
      String batchId, String code, String requestId, String errorCode, String reason, String payload) {
    execute(
        "INSERT INTO dead_letters(batch_id, code, request_id, error_code, reason, payload, created_at)"
            + " VALUES (?,?,?,?,?,?,?)",
        batchId, code, requestId, errorCode, reason, payload, now());
  }

  // ---------------------------------------------------------------- 查询

  /** @return 批次条目数 */
  public long countItems(String batchId) {
    Long value =
        queryOne(
            "SELECT count(*) FROM items WHERE batch_id=?",
            ps -> ps.setString(1, batchId),
            rs -> rs.getLong(1));
    return value == null ? 0L : value;
  }

  /** @return 批次结论数 */
  public long countFindings(String batchId) {
    Long value =
        queryOne(
            "SELECT count(*) FROM findings WHERE batch_id=?",
            ps -> ps.setString(1, batchId),
            rs -> rs.getLong(1));
    return value == null ? 0L : value;
  }

  /** @return 批次条目列表（按 finding_id 无关的稳定顺序：code + 行号） */
  public List<ChargeItem> items(String batchId) {
    return queryList(
        "SELECT code, name, raw_name, aliases, parent_code, category_code, official_code, content,"
            + " status, price, source_file, source_row, source_version, source_kind"
            + " FROM items WHERE batch_id=? ORDER BY code, source_row, item_id",
        ps -> ps.setString(1, batchId),
        rs -> {
          String price = rs.getString(10);
          String sourceFile = rs.getString(11);
          int sourceRow = rs.getInt(12);
          String sourceVersion = rs.getString(13);
          SourceKind kind = SourceKind.fromCode(rs.getString(14));
          ChargeItem.Builder builder =
              ChargeItem.builder()
                  .code(rs.getString(1))
                  .name(rs.getString(2))
                  .rawName(rs.getString(3))
                  .aliases(splitAliases(rs.getString(4)))
                  .parentCode(rs.getString(5))
                  .categoryCode(rs.getString(6))
                  .officialCode(rs.getString(7))
                  .content(rs.getString(8))
                  .status(parseStatus(rs.getString(9)))
                  .price(price == null || price.isEmpty() ? null : new BigDecimal(price));
          if (sourceFile != null && kind != null) {
            builder.source(
                new com.chaosforge.dictaudit.model.SourceRef(
                    sourceFile, sourceRow, sourceVersion, kind));
          }
          return builder.build();
        });
  }

  /**
   * 按批次 + code 反查一条结论的依据：规则号 / 依据条款 / 依据原文 / 来源文件与行号。
   *
   * <p>没有结论时返回 null，不返回「空依据」对象冒充有据可查。
   */
  public Evidence evidence(String batchId, String code) {
    return queryOne(
        "SELECT batch_id, code, basis_rule, basis_clause, basis_text, source_file, source_row"
            + " FROM findings WHERE batch_id=? AND code=? ORDER BY finding_id LIMIT 1",
        ps -> {
          ps.setString(1, batchId);
          ps.setString(2, code);
        },
        rs -> {
          int row = rs.getInt(7);
          return new Evidence(
              rs.getString(1),
              rs.getString(2),
              rs.getString(3),
              rs.getString(4),
              rs.getString(5),
              rs.getString(6),
              rs.wasNull() ? 0 : row);
        });
  }

  /** @return 批次下全部结论 */
  public List<Finding> findings(String batchId) {
    return queryList(
        "SELECT code, name, verdict, basis_rule, basis_clause, basis_text, empirical,"
            + " source_file, source_row, source_version, source_kind FROM findings"
            + " WHERE batch_id=? ORDER BY finding_id",
        ps -> ps.setString(1, batchId),
        rs -> {
          SourceKind kind = SourceKind.fromCode(rs.getString(11));
          com.chaosforge.dictaudit.model.SourceRef ref =
              new com.chaosforge.dictaudit.model.SourceRef(
                  nullToEmpty(rs.getString(8)),
                  Math.max(1, rs.getInt(9)),
                  rs.getString(10),
                  kind == null ? SourceKind.FILE_DROP : kind);
          com.chaosforge.dictaudit.rules.RuleBasis basis =
              new com.chaosforge.dictaudit.rules.RuleBasis(
                  nullToEmpty(rs.getString(4)),
                  nullToEmpty(rs.getString(5)),
                  nullToEmpty(rs.getString(6)),
                  rs.getInt(7) == 1);
          com.chaosforge.dictaudit.model.Verdict verdict =
              com.chaosforge.dictaudit.model.Verdict.valueOf(
                  rs.getString(3).toUpperCase(java.util.Locale.ROOT));
          return new Finding(rs.getString(1), rs.getString(2), verdict, basis, ref);
        });
  }

  /** @return 批次勾选列表 */
  public List<Selection> selections(String batchId) {
    return queryList(
        "SELECT code, checked, operator, checked_at FROM selections WHERE batch_id=? ORDER BY code",
        ps -> ps.setString(1, batchId),
        rs ->
            new Selection(
                rs.getString(1),
                rs.getInt(2) == 1,
                rs.getString(3),
                parseInstant(rs.getString(4))));
  }

  /** @return 批次调整单列表 */
  public List<ChangeOrder> changeOrders(String batchId) {
    return queryList(
        "SELECT change_ref, code, code_keep, action, target_code, basis_rule, basis_source,"
            + " source_file, source_row, operator_confirmed, submitted_at, status"
            + " FROM change_orders WHERE batch_id=? ORDER BY change_ref",
        ps -> ps.setString(1, batchId),
        rs ->
            new ChangeOrder(
                batchId,
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                Action.fromCode(rs.getString(4)),
                rs.getString(5),
                rs.getString(6),
                rs.getString(7),
                rs.getString(8),
                rs.getInt(9),
                rs.getInt(10) == 1,
                parseInstant(rs.getString(11)),
                ReviewStatus.fromCode(rs.getString(12))));
  }

  /** @return 指定请求号对应的回执，未找到返回 null */
  public Receipt receipt(String requestId) {
    return queryOne(
        "SELECT receipt_no, status, review_url, accepted_at FROM receipts WHERE request_id=? LIMIT 1",
        ps -> ps.setString(1, requestId),
        rs ->
            new Receipt(
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                parseInstant(rs.getString(4))));
  }

  /** @return 批次死信列表 */
  public List<DeadLetter> deadLetters(String batchId) {
    return queryList(
        "SELECT code, request_id, error_code, reason, payload, created_at FROM dead_letters"
            + " WHERE batch_id=? ORDER BY id",
        ps -> ps.setString(1, batchId),
        rs ->
            new DeadLetter(
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                rs.getString(5),
                parseInstant(rs.getString(6))));
  }

  /** @return 批次死信条数 */
  public long countDeadLetters(String batchId) {
    Long value =
        queryOne(
            "SELECT count(*) FROM dead_letters WHERE batch_id=?",
            ps -> ps.setString(1, batchId),
            rs -> rs.getLong(1));
    return value == null ? 0L : value;
  }

  // ---------------------------------------------------------------- 小对象与工具

  /** 结论依据快照：按批次反查时用，字段一一对应界面要展示的三件套。 */
  public record Evidence(
      String batchId,
      String code,
      String ruleId,
      String basisClause,
      String basisText,
      String sourceFile,
      int sourceRow) {}

  /** 死信记录。 */
  public record DeadLetter(
      String code,
      String requestId,
      String errorCode,
      String reason,
      String payload,
      Instant createdAt) {}

  @FunctionalInterface
  private interface SqlConsumer {
    void accept(PreparedStatement ps) throws SQLException;
  }

  @FunctionalInterface
  private interface RowMapper<T> {
    T map(ResultSet rs) throws SQLException;
  }

  @FunctionalInterface
  private interface Work<T> {
    T run() throws SQLException;
  }

  private void execute(String sql, Object... params) {
    try (PreparedStatement ps = connection.prepareStatement(sql)) {
      bind(ps, params);
      ps.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException("状态库写入失败：" + e.getMessage(), e);
    }
  }

  private void execute(String sql) {
    try (Statement statement = connection.createStatement()) {
      statement.execute(sql);
    } catch (SQLException e) {
      throw new IllegalStateException("状态库 DDL 失败：" + e.getMessage(), e);
    }
  }

  private static void bind(PreparedStatement ps, Object[] params) throws SQLException {
    for (int i = 0; i < params.length; i++) {
      ps.setObject(i + 1, params[i]);
    }
  }

  private <T> T inTransaction(Work<T> work) {
    boolean originalAutoCommit;
    try {
      originalAutoCommit = connection.getAutoCommit();
      connection.setAutoCommit(false);
      try {
        T result = work.run();
        connection.commit();
        return result;
      } catch (SQLException e) {
        connection.rollback();
        throw new IllegalStateException("状态库事务失败：" + e.getMessage(), e);
      } finally {
        connection.setAutoCommit(originalAutoCommit);
      }
    } catch (SQLException e) {
      throw new IllegalStateException("状态库事务配置失败：" + e.getMessage(), e);
    }
  }

  private <T> T queryOne(String sql, SqlConsumer binder, RowMapper<T> mapper) {
    List<T> rows = queryList(sql, binder, mapper, 1);
    return rows.isEmpty() ? null : rows.get(0);
  }

  private <T> List<T> queryList(String sql, SqlConsumer binder, RowMapper<T> mapper) {
    return queryList(sql, binder, mapper, -1);
  }

  private <T> List<T> queryList(String sql, SqlConsumer binder, RowMapper<T> mapper, int limit) {
    List<T> result = new ArrayList<>();
    try (PreparedStatement ps = connection.prepareStatement(sql)) {
      binder.accept(ps);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next() && (limit < 0 || result.size() < limit)) {
          result.add(mapper.map(rs));
        }
      }
    } catch (SQLException e) {
      throw new IllegalStateException("状态库查询失败：" + e.getMessage(), e);
    }
    return result;
  }

  private static List<String> splitAliases(String raw) {
    if (raw == null || raw.isEmpty()) {
      return List.of();
    }
    List<String> values = new ArrayList<>();
    for (String value : Arrays.asList(raw.split("\\|", -1))) {
      if (!value.isEmpty()) {
        values.add(value);
      }
    }
    return values;
  }

  private static Status parseStatus(String raw) {
    if (raw == null) {
      return Status.UNKNOWN;
    }
    if ("ACTIVE".equals(raw)) {
      return Status.ACTIVE;
    }
    if ("DISABLED".equals(raw)) {
      return Status.DISABLED;
    }
    return Status.UNKNOWN;
  }

  private static Instant parseInstant(String raw) {
    if (raw == null || raw.isEmpty()) {
      return null;
    }
    try {
      return Instant.parse(raw);
    } catch (Exception e) {
      return null;
    }
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  private static String now() {
    return Instant.now().toString();
  }

  @Override
  public void close() {
    try {
      connection.close();
    } catch (SQLException e) {
      throw new IllegalStateException("状态库关闭失败", e);
    }
  }
}
