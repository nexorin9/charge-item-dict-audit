package com.chaosforge.dictaudit.submit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Action;
import com.chaosforge.dictaudit.model.Selection;
import com.chaosforge.dictaudit.model.Verdict;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 人工确认边界：未勾选不得提交、撤回后不得提交、已提交不得本地撤回、无自动勾选入口。 */
class SelectionServiceTest {

  @Test
  void uncheckedSubmit_isRejectedBeforeRequest() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      SubmitService service = service(server);
      ChangeOrder draft = SubmitFixtures.draft("B-1", "010101001", Action.MERGE, "010101002");
      assertFalse(draft.operatorConfirmed());

      SubmitService.BatchSummary summary = service.submitBatch("B-1", List.of(draft));
      assertEquals(0, summary.success());
      assertEquals(1, summary.errorCounts().getOrDefault("E-SUBMIT-UNCONFIRMED", 0));
      assertEquals(0, server.requestCount(), "未勾选不得发出任何请求");
    }
  }

  @Test
  void checkedSubmit_succeedsWithOperatorConfirmed() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      SelectionService selections = new SelectionService();
      selections.select("010101001", SubmitFixtures.OPERATOR, SubmitFixtures.CHECKED_AT);
      assertTrue(selections.isChecked("010101001"));
      Selection selection = selections.get("010101001");
      assertEquals("王会计", selection.operator());
      assertEquals(SubmitFixtures.CHECKED_AT, selection.checkedAt());

      ChangeOrder order = ChangeOrderBuilder.build("B-1",
          SubmitFixtures.decision("010101001", Action.MERGE, "010101002"),
          selections.get("010101001"));
      assertTrue(order.operatorConfirmed());

      SubmitService.BatchSummary summary = service(server, selections).submitBatch("B-1", List.of(order));
      assertEquals(1, summary.success());
      assertEquals(1, server.requestCount());
      assertTrue(server.requests().get(0).body.contains("\"operator_confirmed\":true"));
    }
  }

  @Test
  void afterUnselect_submitIsRejected() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      SelectionService selections = new SelectionService();
      selections.select("010101001", SubmitFixtures.OPERATOR, SubmitFixtures.CHECKED_AT);
      selections.unselect("010101001", "李复核", Instant.parse("2026-01-02T00:00:00Z"));
      assertFalse(selections.isChecked("010101001"));

      assertThrows(IllegalStateException.class, () -> ChangeOrderBuilder.build("B-1",
          SubmitFixtures.decision("010101001", Action.MERGE, "010101002"),
          selections.get("010101001")));

      ChangeOrder draft = SubmitFixtures.draft("B-1", "010101001", Action.MERGE, "010101002");
      SubmitService.BatchSummary summary = service(server, selections).submitBatch("B-1", List.of(draft));
      assertEquals(0, summary.success());
      assertEquals(0, server.requestCount());
    }
  }

  @Test
  void submittedItem_cannotBeLocallyWithdrawn() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      SelectionService selections = new SelectionService();
      ChangeOrder order = SubmitFixtures.checked("B-1", "010101001", Action.MERGE, "010101002");
      selections.select(order.code(), SubmitFixtures.OPERATOR, SubmitFixtures.CHECKED_AT);

      SubmitService service = service(server, selections);
      assertEquals(1, service.submitBatch("B-1", List.of(order)).success());
      assertTrue(selections.isSubmitted("010101001"));

      IllegalStateException error = assertThrows(IllegalStateException.class,
          () -> selections.unselect("010101001", "李复核", Instant.now()));
      assertTrue(error.getMessage().contains("E-SUBMIT-STATE"), error.getMessage());
    }
  }

  @Test
  void selectAndUnselect_writeAuditWithOperatorAndTime() {
    List<String> audit = new ArrayList<>();
    SelectionService selections = new SelectionService((action, code, detail) ->
        audit.add(action + "|" + code + "|" + detail));

    selections.select("010101001", "王会计", SubmitFixtures.CHECKED_AT);
    selections.selectBatch(List.of("010101002", "010101003"), "王会计", SubmitFixtures.CHECKED_AT);
    selections.unselect("010101003", "李复核", SubmitFixtures.CHECKED_AT);

    assertEquals(4, audit.size());
    assertTrue(audit.get(0).startsWith("SELECT|010101001|"));
    assertTrue(audit.get(0).contains("王会计"));
    assertTrue(audit.get(3).startsWith("UNSELECT|010101003|"));
    assertTrue(audit.get(3).contains("李复核"));
  }

  @Test
  void semanticVerdict_hasNoAutoSelectEntryPoint() {
    boolean hasAuto = Arrays.stream(SelectionService.class.getDeclaredMethods())
        .anyMatch(method -> method.getName().toLowerCase().contains("auto")
            || Arrays.asList(method.getParameterTypes()).contains(Verdict.class));
    assertFalse(hasAuto, "语义结论不得有自动勾选入口");
  }

  @Test
  void decisionFromFinding_keepsRuleAndSourceAnchor() {
    ChangeOrderBuilder.Decision decision = ChangeOrderBuilder.Decision.fromFinding(
        SubmitFixtures.finding("010101001"), Action.MERGE, "010101002", "010101001", "");
    assertEquals("R1", decision.basisRule());
    assertTrue(decision.basisSource().contains("重复收费"));
    assertEquals("价表-2024.xlsx", decision.sourceFile());
    assertEquals(12, decision.sourceRow());
    assertEquals("010101001", decision.code());
  }

  private static SubmitService service(StubHisServer server) {
    return service(server, new SelectionService());
  }

  private static SubmitService service(StubHisServer server, SelectionService selections) {
    OutboundClient client = new OutboundClient(server.baseUrl(), "test-token",
        HttpClient.newHttpClient());
    return new SubmitService(client, selections, new DeadLetterQueue());
  }
}
