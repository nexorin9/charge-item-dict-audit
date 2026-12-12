package com.chaosforge.dictaudit.submit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Action;
import com.chaosforge.dictaudit.persist.BatchStage;
import java.net.http.HttpClient;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 部分失败不死信丢失、死信重放不重复、认证类停止本批、断点续跑跳过已确认条目。 */
class SubmitServiceTest {

  @Test
  void partialFailure_threeItemsSecondFails_thenReplaySucceedsWithoutDuplicate() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      List<ChangeOrder> orders = List.of(
          SubmitFixtures.checked("B-3", "010101001", Action.MERGE, "010101002"),
          SubmitFixtures.checked("B-3", "010101002", Action.RENAME, null),
          SubmitFixtures.checked("B-3", "010101003", Action.DISABLE, null));
      server.enqueue(StubHisServer.accepted(),
          StubHisServer.json(422, "{\"message\":\"target_code 不存在\"}"),
          StubHisServer.accepted());

      DeadLetterQueue dlq = new DeadLetterQueue();
      SubmitService service = new SubmitService(client(server), new SelectionService(), dlq);
      SubmitService.BatchSummary summary = service.submitBatch("B-3", orders);

      assertEquals(3, summary.total());
      assertEquals(2, summary.success());
      assertEquals(1, summary.deadLetters());
      assertEquals(1, summary.errorCounts().getOrDefault("E-SUBMIT-422", 0));
      assertEquals(3, server.requestCount(), "三条都要实际发出，单条失败不拖垮整批");
      assertEquals(BatchStage.SUBMIT, service.resumeStage("B-3"));

      String failedKey = OutboundClient.idempotencyKey(orders.get(1));
      assertEquals(1, dlq.pending().size());
      DeadLetterQueue.DeadLetter letter = dlq.pending().get(failedKey);
      assertNotNull(letter);
      assertEquals("E-SUBMIT-422", letter.errorCode());
      assertEquals("010101002", letter.order().code());
      assertTrue(letter.requestBody().contains("\"code\":\"010101002\""));
      assertNotNull(letter.lastErrorAt());
      assertEquals(0, letter.retries());
      assertEquals(2, service.receipts().size());

      // 重放第二条：复用原幂等键，成功后不再重提
      server.enqueue(StubHisServer.accepted());
      assertEquals(1, service.replayDeadLetters());
      assertEquals(4, server.requestCount());
      assertTrue(dlq.hasSucceeded(failedKey));
      assertEquals(0, dlq.pending().size());
      assertEquals(3, service.receipts().size());
      assertEquals(3, service.receipts().values().stream().map(Receipt::receiptNo).distinct().count());
      String replayedReceipt = service.receipts().get(failedKey).receiptNo();

      // 再次提交整批：已受理条目全部跳过，不产生第二张单
      SubmitService.BatchSummary resumed = service.submitBatch("B-3", orders);
      assertEquals(0, resumed.success());
      assertEquals(3, resumed.skipped());
      assertEquals(4, server.requestCount());
      assertEquals(replayedReceipt, service.receipts().get(failedKey).receiptNo());
    }
  }

  @Test
  void authFailure_stopsBatchAndDoesNotAdvanceState() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      server.enqueue(StubHisServer.json(401, "{\"message\":\"invalid token\"}"),
          StubHisServer.accepted(), StubHisServer.accepted());
      List<ChangeOrder> orders = List.of(
          SubmitFixtures.checked("B-A", "010101001", Action.MERGE, "010101002"),
          SubmitFixtures.checked("B-A", "010101002", Action.RENAME, null),
          SubmitFixtures.checked("B-A", "010101003", Action.DISABLE, null));
      SelectionService selections = new SelectionService();
      SubmitService service = new SubmitService(client(server), selections, new DeadLetterQueue());

      SubmitService.BatchSummary summary = service.submitBatch("B-A", orders);
      assertEquals(0, summary.success());
      assertEquals(0, summary.deadLetters());
      assertEquals(1, summary.errorCounts().getOrDefault("E-AUTH-401", 0));
      assertEquals(1, server.requestCount(), "认证类错误应停止本批，不再提交后续条目");
      assertEquals("SUBMIT", service.stageOf("B-A"), "认证失败不推进状态");
      assertFalse(selections.isSubmitted("010101001"));
      assertFalse(selections.isSubmitted("010101002"));
      assertFalse(selections.isSubmitted("010101003"));
    }
  }

  @Test
  void restoreReceipt_skipsAlreadyConfirmedItemsOnResume() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      List<ChangeOrder> orders = List.of(
          SubmitFixtures.checked("B-R", "010101001", Action.MERGE, "010101002"),
          SubmitFixtures.checked("B-R", "010101003", Action.DISABLE, null));
      String key = OutboundClient.idempotencyKey(orders.get(0));
      Receipt prior = new Receipt("RC-PRIOR", "pending_review", "u",
          java.time.Instant.parse("2026-01-01T00:00:00Z"));

      SubmitService service = new SubmitService(client(server), new SelectionService(),
          new DeadLetterQueue());
      service.setStage("B-R", BatchStage.SELECTION);
      service.restoreReceipt(key, prior);
      assertEquals(BatchStage.SELECTION, service.resumeStage("B-R"));

      SubmitService.BatchSummary summary = service.submitBatch("B-R", orders);
      assertEquals(1, summary.skipped());
      assertEquals(1, summary.success());
      assertEquals(2, summary.total());
      assertEquals(prior.receiptNo(), service.receipts().get(key).receiptNo());
      assertEquals(1, server.requestCount(), "已确认条目在续跑时不重跑");
    }
  }

  private static OutboundClient client(StubHisServer server) {
    return new OutboundClient(server.baseUrl(), "test-token", HttpClient.newHttpClient());
  }
}
