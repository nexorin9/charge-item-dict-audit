package com.chaosforge.dictaudit.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Statement;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 批次摘要：各计数与阶段耗时落库后与写入值一致。 */
class BatchSummaryTest {

  @Test
  @DisplayName("摘要数字一致：所有计数与七阶段耗时逐项读回相同")
  void summaryNumbersRoundTrip() {
    Instant updated = Instant.parse("2026-01-01T00:00:00Z");
    BatchSummary summary =
        BatchSummary.builder()
            .batchId("B-1")
            .sourceFile("price.xlsx")
            .itemCount(1000)
            .hitCount(4)
            .rejectedCount(2)
            .deadLetterCount(1)
            .failureCount(3)
            .circuitBreakerCount(1)
            .stageMs(BatchStage.INGEST, 11)
            .stageMs(BatchStage.NORMALIZE, 22)
            .stageMs(BatchStage.AUDIT, 33)
            .stageMs(BatchStage.SEMANTIC, 44)
            .stageMs(BatchStage.SELECTION, 55)
            .stageMs(BatchStage.SUBMIT, 66)
            .stageMs(BatchStage.DONE, 77)
            .updatedAt(updated)
            .build();

    try (StateStore store = StateStore.inMemory()) {
      summary.saveTo(store);
      BatchSummary loaded = BatchSummary.loadFrom(store, "B-1");
      assertNotNull(loaded);
      assertEquals("B-1", loaded.batchId());
      assertEquals("price.xlsx", loaded.sourceFile());
      assertEquals(1000, loaded.itemCount());
      assertEquals(4, loaded.hitCount());
      assertEquals(2, loaded.rejectedCount());
      assertEquals(1, loaded.deadLetterCount());
      assertEquals(3, loaded.failureCount());
      assertEquals(1, loaded.circuitBreakerCount());
      for (BatchStage stage : BatchStage.values()) {
        assertEquals(summary.stageMs(stage), loaded.stageMs(stage), "阶段 " + stage + " 耗时应一致");
      }
      assertEquals(updated, loaded.updatedAt());
      assertTrue(loaded.displayText().contains("命中 4"));
      assertTrue(loaded.displayText().contains("死信 1"));
    }
  }

  @Test
  @DisplayName("重复落库覆盖同一批次，不产生第二行；无摘要返回 null")
  void upsertOverwritesAndMissingReturnsNull() throws Exception {
    try (StateStore store = StateStore.inMemory()) {
      assertNull(BatchSummary.loadFrom(store, "B-MISSING"));

      BatchSummary.builder().batchId("B-2").itemCount(1).hitCount(1).build().saveTo(store);
      BatchSummary.builder().batchId("B-2").itemCount(9).hitCount(8).build().saveTo(store);

      try (Statement statement = store.connection().createStatement();
          var rs = statement.executeQuery("SELECT count(*) FROM batches WHERE batch_id='B-2'")) {
        rs.next();
        assertEquals(1, rs.getInt(1));
      }
      BatchSummary loaded = BatchSummary.loadFrom(store, "B-2");
      assertNotNull(loaded);
      assertEquals(9, loaded.itemCount());
      assertEquals(8, loaded.hitCount());
    }
  }
}
