package com.chaosforge.dictaudit.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 审计链：未改通过、篡改指出序号、三种时间线反查。 */
class AuditChainTest {

  @Test
  @DisplayName("未篡改：verify 通过，且每条都以上一条哈希为前置")
  void untouchedChainPasses() {
    try (AuditChain chain = AuditChain.inMemory()) {
      chain.append("B1", "C1", "REQ1", "INGEST", "取数完成");
      chain.append("B1", "C1", "REQ1", "AUDIT", "同码重复");
      chain.append("B1", "C2", "REQ2", "SELECTION", "人工勾选");
      chain.append("B2", "C1", "REQ3", "SUBMIT", "提交调整单");

      AuditChain.Verification verification = chain.verify();
      assertTrue(verification.ok(), verification.message());
      assertTrue(verification.tamperedSeqs().isEmpty());

      List<AuditChain.Entry> entries = chain.queryByBatch("B1");
      assertEquals(3, entries.size());
      assertEquals(AuditChain.GENESIS, entries.get(0).prevHash());
      assertEquals(entries.get(0).hash(), entries.get(1).prevHash(), "链式哈希应逐条相接");
      assertEquals(entries.get(1).hash(), entries.get(2).prevHash());
    }
  }

  @Test
  @DisplayName("篡改检测：手工改一条后 verify 报错并指出被改动的序号")
  void tamperedChainReportsSequence(@TempDir Path temp) throws Exception {
    Path db = temp.resolve("chain.db");
    try (StateStore store = new StateStore(db)) {
      AuditChain chain = new AuditChain(store);
      chain.append("B1", "C1", "REQ1", "INGEST", "原文一");
      chain.append("B1", "C1", "REQ1", "AUDIT", "原文二");
      chain.append("B1", "C2", "REQ2", "SUBMIT", "原文三");

      // 绕过只增不改的业务接口，直接从底层连接改库来模拟篡改
      try (Statement statement = store.connection().createStatement()) {
        int changed =
            statement.executeUpdate("UPDATE audit_log SET detail='被篡改的内容' WHERE seq=2");
        assertEquals(1, changed);
      }

      AuditChain.Verification verification = chain.verify();
      assertFalse(verification.ok(), "篡改后不应信任该链");
      assertTrue(verification.tamperedSeqs().contains(2L), "应指出被改动的序号 2，实际：" + verification.tamperedSeqs());
      assertTrue(verification.message().contains("E-AUDIT-TAMPER"));
      assertTrue(verification.message().contains("2"));
    }
  }

  @Test
  @DisplayName("三种反查：按批次、按 code、按 request_id，以及批次+code 时间线")
  void threeTimelineQueries() {
    try (AuditChain chain = AuditChain.inMemory()) {
      chain.append("B1", "C1", "REQ1", "INGEST", "取数");
      chain.append("B1", "C1", "REQ1", "AUDIT", "体检");
      chain.append("B1", "C2", "REQ2", "SELECTION", "勾选");
      chain.append("B2", "C1", "REQ3", "SUBMIT", "提交");

      assertEquals(3, chain.queryByBatch("B1").size());
      assertEquals(3, chain.queryByCode("C1").size());
      assertEquals(2, chain.queryByRequestId("REQ1").size());
      assertEquals(2, chain.timeline("B1", "C1").size());
      assertEquals(4, chain.timeline(null, null).size());
      assertTrue(
          chain.timeline("B1", "C1").stream()
              .allMatch(entry -> "B1".equals(entry.batchId()) && "C1".equals(entry.code())));
    }
  }

  @Test
  @DisplayName("哈希输入稳定：同样的字段重算得到同样的 SHA-256（64 位十六进制）")
  void hashIsDeterministicSha256() {
    String hash =
        AuditChain.computeHash(
            AuditChain.GENESIS, 1L, "B1", "C1", "REQ1", "INGEST", "2026-01-01T00:00:00Z", "详情");
    assertEquals(64, hash.length());
    assertTrue(hash.matches("[0-9a-f]{64}"));
    assertEquals(
        hash,
        AuditChain.computeHash(
            AuditChain.GENESIS, 1L, "B1", "C1", "REQ1", "INGEST", "2026-01-01T00:00:00Z", "详情"));
    assertFalse(
        hash.equals(
            AuditChain.computeHash(
                AuditChain.GENESIS, 1L, "B1", "C1", "REQ1", "INGEST", "2026-01-01T00:00:00Z", "改了")));
  }
}
