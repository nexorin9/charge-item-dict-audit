package com.chaosforge.dictaudit.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.ingest.support.FakeJdbc;
import com.chaosforge.dictaudit.ingest.support.SharedFixture;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.Status;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 只读视图 adapter 的失败路径与真实 SQL 路径测试。 */
class JdbcDictViewAdapterTest {

  private static final String VIEW = "v_his_charge_item_dict";
  private static final String BATCH = "DB-EXPORT-2024-001";

  private IngestResult readWith(List<String> columns, List<Map<String, String>> rows, String queryError)
      throws Exception {
    Connection connection = FakeJdbc.connection(columns, rows, queryError);
    return new JdbcDictViewAdapter(connection, VIEW, BATCH).read();
  }

  @Test
  @DisplayName("列改名：预检抛异常且文案含「视图无 parent_code 列，疑似已改名为 up_code」")
  void columnRenamed() throws Exception {
    List<String> columns = new ArrayList<>(SharedFixture.jdbcColumns());
    columns.remove("parent_code");
    columns.add("up_code");
    Connection connection = FakeJdbc.connection(columns, SharedFixture.jdbcRows());

    JdbcDictViewAdapter.ColumnPrecheckException error =
        assertThrows(
            JdbcDictViewAdapter.ColumnPrecheckException.class,
            () -> new JdbcDictViewAdapter(connection, VIEW, BATCH).precheckColumns(connection, VIEW));
    assertTrue(error.getMessage().contains("视图无 parent_code 列，疑似已改名为 up_code"));
    assertEquals("E-DB-COL", error.errorCode());

    IngestResult result = new JdbcDictViewAdapter(connection, VIEW, BATCH).read();
    assertEquals("E-DB-COL", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("文件投递路径"));
    assertTrue(result.items().isEmpty(), "预检失败不得继续取数");
  }

  @Test
  @DisplayName("视图不存在：E-DB-VIEW 且提示核对视图名")
  void viewMissing() throws Exception {
    IngestResult result =
        readWith(SharedFixture.jdbcColumns(), List.of(), "ORA-00942: table or view does not exist");
    assertEquals("E-DB-VIEW", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("视图不存在"));
    assertTrue(result.failures().get(0).reason().contains(VIEW));
  }

  @Test
  @DisplayName("只读账号无 SELECT 权限：E-DB-PERM 且提示联系信息科")
  void permissionDenied() throws Exception {
    IngestResult result =
        readWith(SharedFixture.jdbcColumns(), List.of(), "ORA-01031: insufficient privileges");
    assertEquals("E-DB-PERM", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("联系信息科"));
  }

  @Test
  @DisplayName("连不上：E-DB-CONN 且点名连接参数")
  void connectionRefused() throws Exception {
    IngestResult result =
        readWith(SharedFixture.jdbcColumns(), List.of(), "Connection refused: connect");
    assertEquals("E-DB-CONN", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("HIS_DICT_DB_URL"));
  }

  @Test
  @DisplayName("未知 status：落 UNKNOWN 并计警告，不中断整批")
  void unknownStatus() throws Exception {
    List<Map<String, String>> rows = SharedFixture.jdbcRows();
    rows.get(0).put("status", "挂起");
    IngestResult result = readWith(SharedFixture.jdbcColumns(), rows, null);
    assertEquals(12, result.items().size());
    assertEquals(Status.UNKNOWN, result.items().get(0).status());
    assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("挂起")));
  }

  @Test
  @DisplayName("脏行：缺项目编码进失败清单并带行号")
  void dirtyRow() throws Exception {
    List<Map<String, String>> rows = SharedFixture.jdbcRows();
    rows.get(2).put("code", "");
    IngestResult result = readWith(SharedFixture.jdbcColumns(), rows, null);
    assertEquals(11, result.items().size());
    assertEquals(1, result.failures().size());
    assertEquals("E-READ-002", result.failures().get(0).errorCode());
    assertEquals(3, result.failures().get(0).sourceRow(), "行号应指到结果集第 3 行");
  }

  @Test
  @DisplayName("非 UTF-8 乱码：含替换字符的行进失败清单，不静默进目录")
  void mojibake() throws Exception {
    List<Map<String, String>> rows = SharedFixture.jdbcRows();
    rows.get(1).put("name", "乱码\ufffd项目");
    IngestResult result = readWith(SharedFixture.jdbcColumns(), rows, null);
    assertTrue(result.failures().stream().anyMatch(f -> "E-READ-001".equals(f.errorCode())));
    assertEquals(11, result.items().size());
  }

  @Test
  @DisplayName("真实 SQLite 连接：只执行 SELECT，source_file 取批次号、source_row 取行序")
  void realSqlitePath() throws Exception {
    try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
      try (Statement statement = connection.createStatement()) {
        statement.executeUpdate(
            "CREATE TABLE " + VIEW + " (code TEXT, name TEXT, aliases TEXT, parent_code TEXT,"
                + " category_code TEXT, official_code TEXT, content TEXT, status TEXT,"
                + " price TEXT, source_version TEXT)");
        statement.executeUpdate(
            "INSERT INTO " + VIEW + " VALUES ('010101000','诊察费','','','0101','010101000',"
                + "'父级','启用','0.00','2024年版')");
        statement.executeUpdate(
            "INSERT INTO " + VIEW + " VALUES ('010101001','一般诊察费','普通门诊','010101000',"
                + "'0101','010101001','子项','启用','15.00','2024年版')");
      }
      IngestResult result = new JdbcDictViewAdapter(connection, VIEW, BATCH).read();
      assertTrue(result.failures().isEmpty(), "真实 SQL 路径不应失败：" + result.failures());
      assertEquals(2, result.items().size());
      assertEquals(BATCH, result.items().get(0).source().sourceFile());
      assertEquals(1, result.items().get(0).source().sourceRow());
      assertEquals(2, result.items().get(1).source().sourceRow());
      assertEquals(SourceKind.JDBC_VIEW, result.items().get(0).source().sourceKind());
      assertEquals(
          "010101000",
          result.items().get(1).parentCode(),
          "合并/父子字段必须从视图列正确映射");
    }
  }

  @Test
  @DisplayName("sourceVersion：视图有版本列时取版本而非批次号")
  void sourceVersionComesFromView() throws Exception {
    IngestResult result = readWith(SharedFixture.jdbcColumns(), SharedFixture.jdbcRows(), null);
    assertEquals("2024年版", result.items().get(0).source().sourceVersion());
  }

}
