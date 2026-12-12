package com.chaosforge.dictaudit.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Action;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.ReviewStatus;
import com.chaosforge.dictaudit.model.Selection;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.RuleBasis;
import com.chaosforge.dictaudit.submit.ChangeOrder;
import com.chaosforge.dictaudit.submit.Receipt;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 状态库：八表 schema、向前迁移、千条反查一致性、各对象往返。 */
class StateStoreTest {

  @Test
  @DisplayName("新库：八张业务表齐全，schema 版本为当前版本")
  void freshDatabaseHasEightTables() {
    try (StateStore store = StateStore.inMemory()) {
      assertTrue(store.hasAllTables(), "八张表应全部存在");
      assertEquals(StateStore.SCHEMA_VERSION, store.schemaVersion());
    }
  }

  @Test
  @DisplayName("向前迁移：旧版库（版本1、缺表缺列）升级后八表齐全且原数据保留")
  void legacyDatabaseMigratesForward(@TempDir Path temp) throws Exception {
    Path db = temp.resolve("legacy.db");
    try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + db);
        Statement statement = connection.createStatement()) {
      statement.execute("CREATE TABLE schema_version(version INTEGER NOT NULL)");
      statement.execute("INSERT INTO schema_version(version) VALUES(1)");
      statement.execute("CREATE TABLE batches(batch_id TEXT PRIMARY KEY, source_file TEXT)");
      statement.execute("INSERT INTO batches(batch_id, source_file) VALUES('B-OLD','old.xlsx')");
      // 其余七张表在旧库里都不存在，摘要列也不存在
      try (var rs = statement.executeQuery("SELECT count(*) FROM sqlite_master WHERE type='table'")) {
        rs.next();
        assertEquals(2, rs.getInt(1));
      }
    }

    try (StateStore store = new StateStore(db)) {
      assertTrue(store.hasAllTables(), "迁移后八张表应齐全");
      assertEquals(StateStore.SCHEMA_VERSION, store.schemaVersion(), "版本号应升级到当前版本");
      BatchSummary summary =
          BatchSummary.builder().batchId("B-OLD").sourceFile("old.xlsx").itemCount(7).build();
      summary.saveTo(store); // 旧 batches 缺摘要列，靠 ALTER 补齐后才写得进去
      assertNotNull(BatchSummary.loadFrom(store, "B-OLD"));
      assertEquals(7, BatchSummary.loadFrom(store, "B-OLD").itemCount());
    }
  }

  @Test
  @DisplayName("千条写入并重开：条目数与结论依据反查条数一致")
  void thousandItemsRoundTrip(@TempDir Path temp) {
    Path db = temp.resolve("state.db");
    String file = "batch.xlsx";
    List<ChargeItem> items = new ArrayList<>();
    for (int i = 1; i <= 1000; i++) {
      items.add(item("C" + i, i, file));
    }
    try (StateStore store = new StateStore(db)) {
      store.createBatch("B-1", file);
      assertEquals(1000, store.appendItems("B-1", items));
      for (ChargeItem item : items) {
        store.saveFinding(
            "B-1",
            new Finding(
                item.code(),
                item.name(),
                Verdict.DUPLICATE,
                new RuleBasis("R1", "条款-" + item.code(), "原文-" + item.code()),
                item.source()));
      }
      assertEquals(1000, store.countItems("B-1"));
      assertEquals(1000, store.countFindings("B-1"));
      assertEquals(1000, store.items("B-1").size());
      for (int code : new int[] {1, 500, 1000}) {
        StateStore.Evidence evidence = store.evidence("B-1", "C" + code);
        assertNotNull(evidence, "每条结论都应能反查到依据");
        assertEquals("R1", evidence.ruleId());
        assertEquals("条款-C" + code, evidence.basisClause());
        assertEquals(code, evidence.sourceRow());
      }
    }
    // 重开库后仍可查到同样条数，确认真的落盘而不是只留在内存
    try (StateStore store = new StateStore(db)) {
      assertEquals(1000, store.countItems("B-1"));
      assertEquals(1000, store.countFindings("B-1"));
    }
  }

  @Test
  @DisplayName("阶段推进、勾选、调整单、回执、死信均可写入并查回")
  void writesAndQueriesAllObjects() {
    try (StateStore store = StateStore.inMemory()) {
      store.createBatch("B-2", "sample.xlsx");
      assertEquals(BatchStage.INGEST, store.stage("B-2"));
      store.setStage("B-2", BatchStage.AUDIT);
      assertEquals(BatchStage.AUDIT, store.stage("B-2"));

      store.saveSelection("B-2", new Selection("C1", true, "审核员", Instant.now()));
      assertEquals(1, store.selections("B-2").size());
      assertTrue(store.selections("B-2").get(0).checked());

      ChangeOrder order =
          new ChangeOrder(
              "B-2", "CHG-1", "C1", "C1", Action.MERGE, "C2", "R1", "条款", "sample.xlsx", 3,
              true, Instant.now(), ReviewStatus.PENDING_REVIEW);
      store.saveChangeOrder(order);
      assertEquals(1, store.changeOrders("B-2").size());
      assertEquals("CHG-1", store.changeOrders("B-2").get(0).changeRef());

      store.saveReceipt(
          "B-2", "CHG-1", new Receipt("RCP-1", "accepted", "http://review/1", Instant.now()));
      assertNotNull(store.receipt("CHG-1"));
      assertEquals("RCP-1", store.receipt("CHG-1").receiptNo());

      store.saveDeadLetter("B-2", "C9", "REQ-9", "E-SUBMIT-422", "字段校验失败", "payload");
      assertEquals(1, store.countDeadLetters("B-2"));
      assertEquals("E-SUBMIT-422", store.deadLetters("B-2").get(0).errorCode());
    }
  }

  @Test
  @DisplayName("不存在的批次返回空而非编造数据")
  void missingBatchReturnsNullEvidence() {
    try (StateStore store = StateStore.inMemory()) {
      assertEquals(null, store.evidence("B-NOT-EXIST", "C1"));
      assertEquals(0L, store.countItems("B-NOT-EXIST"));
      assertEquals(null, store.receipt("REQ-NOT-EXIST"));
    }
  }

  private static ChargeItem item(String code, int row, String file) {
    return ChargeItem.builder()
        .code(code)
        .name("项目" + code)
        .source(new SourceRef(file, row, "2024年版", SourceKind.FILE_DROP))
        .build();
  }
}
