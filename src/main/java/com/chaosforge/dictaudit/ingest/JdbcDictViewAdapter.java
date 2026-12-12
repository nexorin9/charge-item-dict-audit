package com.chaosforge.dictaudit.ingest;

import com.chaosforge.dictaudit.config.AppConfig;
import com.chaosforge.dictaudit.errors.ErrorCodes;
import com.chaosforge.dictaudit.io.NameNormalizer;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 取数形态二：财务处维护库的只读视图。
 *
 * <p>只读账号、连接参数全部来自环境变量（{@code HIS_DICT_DB_URL / _USER / _PASSWORD}），
 * 视图名来自 {@code HIS_DICT_DB_VIEW}。本类<b>只执行 SELECT</b>，没有任何写操作。
 *
 * <p>启动查询前先做列存在性预检（{@link DatabaseMetaData#getColumns}）：
 * 缺 {@code parent_code} 时抛 {@link ColumnPrecheckException}，文案明确提示
 * 「视图无 parent_code 列，疑似已改名为 up_code」，并提示改用文件投递路径——不猜映射。
 *
 * <p>视图没有 source_file / source_row 字段，这里用导出批次号反推 sourceFile、
 * 用结果集行序填 sourceRow，保证每条条目仍能点回来源。
 */
public final class JdbcDictViewAdapter implements ChargeItemSource {

  /** 扩展错误码：ErrorCodes 未登记「连不上」，单独给可读中文文案。 */
  private static final String E_DB_CONN = "E-DB-CONN";
  private static final String DEFAULT_BATCH_NO = "DB-EXPORT-2024-001";

  private static final List<String> REQUIRED_COLUMNS = List.of("code", "name", "parent_code");
  private static final List<String> OPTIONAL_COLUMNS =
      List.of("aliases", "category_code", "official_code", "content", "status", "price", "source_version");

  private final Connection injectedConnection;
  private final String viewName;
  private final String batchNo;

  /** 从环境变量构造：连接参数与视图名延迟到 read() 时读取。 */
  public JdbcDictViewAdapter() {
    this(null, null, null);
  }

  /** 可注入 Connection 的构造重载：测试替身只在测试层使用。 */
  public JdbcDictViewAdapter(Connection connection, String viewName, String batchNo) {
    this.injectedConnection = connection;
    this.viewName = viewName;
    this.batchNo = batchNo == null || batchNo.trim().isEmpty() ? DEFAULT_BATCH_NO : batchNo.trim();
  }

  /** 可注入 Connection 的简重载：视图名与批次号走默认。 */
  public JdbcDictViewAdapter(Connection connection) {
    this(connection, null, null);
  }

  @Override
  public String name() {
    return "只读数据库视图";
  }

  @Override
  public List<ChargeItem> listItems() throws Exception {
    return read().items();
  }

  /**
   * 列存在性预检：缺必需列时抛带中文文案与错误码的异常。
   *
   * @param connection 只读连接
   * @param view 视图名
   * @return 视图实际列名（小写 key → 真实列名）
   * @throws SQLException 读取元数据失败
   * @throws ColumnPrecheckException 缺必需列，文案点名疑似改名
   */
  public Map<String, String> precheckColumns(Connection connection, String view) throws SQLException {
    DatabaseMetaData metaData = connection.getMetaData();
    Set<String> actual = new LinkedHashSet<>();
    try (ResultSet columns =
        metaData.getColumns(null, null, view, "%")) {
      while (columns.next()) {
        String label = columns.getString("COLUMN_NAME");
        if (label != null && !label.trim().isEmpty()) {
          actual.add(label.trim());
        }
      }
    }
    if (actual.isEmpty()) {
      // 元数据为空时退一步用结果集元数据探测，避免少数驱动不返回 getColumns 清单就误判
      try (Statement statement = connection.createStatement();
          ResultSet probe = statement.executeQuery("SELECT * FROM " + view + " WHERE 1=0")) {
        ResultSetMetaData probeMeta = probe.getMetaData();
        for (int i = 1; i <= probeMeta.getColumnCount(); i++) {
          actual.add(probeMeta.getColumnLabel(i));
        }
      }
    }
    Map<String, String> labels = new LinkedHashMap<>();
    for (String column : actual) {
      labels.putIfAbsent(column.toLowerCase(Locale.ROOT), column);
    }
    for (String required : REQUIRED_COLUMNS) {
      if (!labels.containsKey(required)) {
        if ("parent_code".equals(required)) {
          throw new ColumnPrecheckException(
              "列存在性预检失败：视图无 parent_code 列，疑似已改名为 up_code。"
                  + "请提示改用文件投递路径，或让维护方把列改回 parent_code（E-DB-COL）。");
        }
        throw new ColumnPrecheckException(
            "列存在性预检失败：视图缺少必需列「" + required + "」，实际列清单："
                + actual + "。请补齐列或改用文件投递路径（E-DB-COL）。");
      }
    }
    return labels;
  }

  /** 列预检失败异常：带错误码，便于调用方直接落失败清单。 */
  public static final class ColumnPrecheckException extends IllegalStateException {
    private final String errorCode;

    public ColumnPrecheckException(String message) {
      super(message);
      this.errorCode = ErrorCodes.get("E-DB-COL").code();
    }

    public String errorCode() {
      return errorCode;
    }
  }

  @Override
  public IngestResult read() throws Exception {
    List<ChargeItem> items = new ArrayList<>();
    List<IngestResult.IngestFailure> failures = new ArrayList<>();
    List<String> warnings = new ArrayList<>();

    Connection connection = injectedConnection;
    boolean owned = false;
    String view = viewName;
    try {
      if (view == null || view.trim().isEmpty()) {
        view = AppConfig.get().dbView();
      }
      if (!view.matches("[A-Za-z_][A-Za-z0-9_$.]*")) {
        failures.add(
            new IngestResult.IngestFailure(
                view,
                0,
                ErrorCodes.get("E-DB-VIEW").code(),
                "视图名不合法（" + view + "）：只允许字母、数字、下划线、点。请核对 HIS_DICT_DB_VIEW。"));
        return new IngestResult(items, failures, warnings, SourceKind.JDBC_VIEW);
      }

      if (connection == null) {
        connection = openConnection();
        owned = true;
      }

      Map<String, String> labels;
      try {
        labels = precheckColumns(connection, view);
      } catch (ColumnPrecheckException e) {
        failures.add(new IngestResult.IngestFailure(view, 0, e.errorCode(), e.getMessage()));
        return new IngestResult(items, failures, warnings, SourceKind.JDBC_VIEW);
      }

      List<String> selectColumns = new ArrayList<>();
      for (String column : REQUIRED_COLUMNS) {
        selectColumns.add(labels.get(column));
      }
      for (String column : OPTIONAL_COLUMNS) {
        if (labels.containsKey(column)) {
          selectColumns.add(labels.get(column));
        }
      }
      String sql = "SELECT " + String.join(", ", selectColumns) + " FROM " + view;

      int unknownStatusCount = 0;
      int rowIndex = 0;
      // 全程只执行 SELECT；没有任何 INSERT / UPDATE / DELETE / DDL
      try (Statement statement = connection.createStatement();
          ResultSet resultSet = statement.executeQuery(sql)) {
        while (resultSet.next()) {
          rowIndex++;
          String code = cell(resultSet, labels, "code");
          String name = cell(resultSet, labels, "name");
          if (hasReplacementChar(code) || hasReplacementChar(name)) {
            failures.add(
                new IngestResult.IngestFailure(
                    batchNo,
                    rowIndex,
                    ErrorCodes.get("E-READ-001").code(),
                    "第 " + rowIndex + " 行字段含乱码替换字符（疑似非 UTF-8 编码），已进失败清单。"
                        + ErrorCodes.get("E-READ-001").action()));
            continue;
          }
          if (code.isEmpty()) {
            failures.add(
                new IngestResult.IngestFailure(
                    batchNo,
                    rowIndex,
                    ErrorCodes.get("E-READ-002").code(),
                    "第 " + rowIndex + " 行缺少项目编码(code)，已进失败清单，未计入目录。"));
            continue;
          }
          if (name.isEmpty()) {
            failures.add(
                new IngestResult.IngestFailure(
                    batchNo,
                    rowIndex,
                    ErrorCodes.get("E-READ-002").code(),
                    "第 " + rowIndex + " 行（code=" + code + "）缺少项目名称(name)，已进失败清单，未计入目录。"));
            continue;
          }

          String rawStatus = cell(resultSet, labels, "status");
          Status status = Status.parse(rawStatus);
          if (!rawStatus.isEmpty() && status == Status.UNKNOWN) {
            unknownStatusCount++;
            warnings.add(
                "第 " + rowIndex + " 行（code=" + code + "）状态取值「" + rawStatus
                    + "」无法识别，已记为 unknown，不中断整批。");
          }

          String version = cell(resultSet, labels, "source_version");
          if (version.isEmpty()) {
            version = batchNo;
          }
          try {
            items.add(
                ChargeItem.builder()
                    .code(code)
                    .name(NameNormalizer.normalize(name))
                    .rawName(name)
                    .aliases(splitAliases(cell(resultSet, labels, "aliases")))
                    .parentCode(cell(resultSet, labels, "parent_code"))
                    .categoryCode(cell(resultSet, labels, "category_code"))
                    .officialCode(cell(resultSet, labels, "official_code"))
                    .content(cell(resultSet, labels, "content"))
                    .status(status)
                    .price(parsePrice(cell(resultSet, labels, "price")))
                    .source(new SourceRef(batchNo, rowIndex, version, SourceKind.JDBC_VIEW))
                    .build());
          } catch (RuntimeException e) {
            failures.add(
                new IngestResult.IngestFailure(
                    batchNo,
                    rowIndex,
                    ErrorCodes.get("E-READ-001").code(),
                    "第 " + rowIndex + " 行（code=" + code + "）映射为统一条目失败：" + e.getMessage()));
          }
        }
      }
      if (unknownStatusCount > 0) {
        warnings.add("未知状态枚举共 " + unknownStatusCount + " 条，已记 unknown 并继续取数。");
      }
      warnings.add("只读视图共取回 " + items.size() + " 行，失败 " + failures.size() + " 行。");
      return new IngestResult(items, failures, warnings, SourceKind.JDBC_VIEW);
    } catch (SQLException e) {
      failures.add(classifySqlError(e, view));
      return new IngestResult(items, failures, warnings, SourceKind.JDBC_VIEW);
    } finally {
      if (owned && connection != null) {
        try {
          connection.close();
        } catch (SQLException ignored) {
          // 关闭失败不影响本次取数结果，不覆盖已有失败原因
        }
      }
    }
  }

  /** 真实连接：仅 Oracle 走 ojdbc 驱动，其余 JDBC URL 交给对应已注册的驱动。 */
  private static Connection openConnection() throws SQLException {
    String url = AppConfig.get().dbUrl();
    String user = AppConfig.get().dbUser();
    String password = AppConfig.get().dbPassword();
    if (url == null || url.trim().isEmpty()) {
      throw new SQLException("环境变量 HIS_DICT_DB_URL 未设置：无法连接只读视图");
    }
    if (url.toLowerCase(Locale.ROOT).startsWith("jdbc:oracle:")) {
      try {
        Class.forName("oracle.jdbc.OracleDriver");
      } catch (ClassNotFoundException e) {
        throw new SQLException("Oracle 驱动未找到：请确认 ojdbc 依赖在 classpath 上");
      }
    }
    return DriverManager.getConnection(url, user, password);
  }

  /** SQL 异常 → 中文错误 + 错误码 + 可操作提示。 */
  private static IngestResult.IngestFailure classifySqlError(SQLException error, String view) {
    String message = error.getMessage() == null ? "" : error.getMessage();
    String upper = message.toUpperCase(Locale.ROOT);
    String lower = message.toLowerCase(Locale.ROOT);
    String reason;
    String code;
    if (upper.contains("ORA-01031")
        || lower.contains("permission denied")
        || lower.contains("insufficient privileges")
        || lower.contains("access denied")) {
      code = ErrorCodes.get("E-DB-PERM").code();
      reason = "只读账号无 SELECT 权限（" + message + "）。" + ErrorCodes.get("E-DB-PERM").action();
    } else if (upper.contains("ORA-00942")
        || lower.contains("no such table")
        || lower.contains("view does not exist")
        || lower.contains("doesn't exist")) {
      code = ErrorCodes.get("E-DB-VIEW").code();
      reason = "视图不存在（" + view + "）：" + message + "。" + ErrorCodes.get("E-DB-VIEW").action();
    } else if (lower.contains("timeout")
        || upper.contains("ORA-12541")
        || upper.contains("ORA-12154")
        || lower.contains("connection refused")
        || lower.contains("unable to open")
        || lower.contains("connect")) {
      code = E_DB_CONN;
      reason = "无法连接数据库或连接超时：" + message
          + "。请检查 HIS_DICT_DB_URL / HIS_DICT_DB_USER / HIS_DICT_DB_PASSWORD 与网络可达性。";
    } else {
      code = E_DB_CONN;
      reason = "只读视图取数失败（SQLState=" + error.getSQLState() + "）：" + message
          + "。请核对视图定义与连接参数，或改用文件投递路径。";
    }
    return new IngestResult.IngestFailure(view, 0, code, reason);
  }

  private static String cell(ResultSet resultSet, Map<String, String> labels, String key)
      throws SQLException {
    String label = labels.get(key);
    if (label == null) {
      return "";
    }
    String value = resultSet.getString(label);
    return value == null ? "" : value.trim();
  }

  private static boolean hasReplacementChar(String value) {
    return value != null && value.indexOf('\uFFFD') >= 0;
  }

  private static List<String> splitAliases(String raw) {
    if (raw.isEmpty()) {
      return List.of();
    }
    List<String> result = new ArrayList<>();
    for (String part : raw.split("[、,，;；/／|]")) {
      if (!part.trim().isEmpty()) {
        result.add(part.trim());
      }
    }
    return result;
  }

  private static BigDecimal parsePrice(String raw) {
    if (raw.isEmpty()) {
      return null;
    }
    try {
      return new BigDecimal(raw);
    } catch (NumberFormatException e) {
      return null;
    }
  }
}
