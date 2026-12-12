package com.chaosforge.dictaudit.submit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Action;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** 十种答复各一条断言，并按错误族分流；矩阵报告与代码同源。 */
class SubmitErrorMatrixTest {

  private static final ChangeOrder ORDER =
      SubmitFixtures.checked("B-E", "010101001", Action.MERGE, "010101002");

  @Test
  void http401_authenticatesAndStopsBatch() throws Exception {
    assertStatus(401, "E-AUTH-401");
    SubmitErrorMatrix.Outcome outcome = SubmitErrorMatrix.forCode("E-AUTH-401");
    assertEquals(SubmitErrorMatrix.Family.AUTH, outcome.family());
    assertTrue(outcome.stopBatch());
    assertFalse(outcome.deadLetter());
  }

  @Test
  void http403_authenticatesAndStopsBatch() throws Exception {
    assertStatus(403, "E-AUTH-401");
    assertTrue(SubmitErrorMatrix.forStatus(403).stopBatch());
  }

  @Test
  void http404_goesToDeadLetter() throws Exception {
    assertStatus(404, "E-SUBMIT-404");
    assertTrue(SubmitErrorMatrix.forStatus(404).deadLetter());
  }

  @Test
  void http409_reusesOriginalReceipt() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      server.enqueue(StubHisServer.accepted());
      OutboundClient client = client(server);
      Receipt first = client.submit(ORDER);
      Receipt second = client.submit(ORDER); // stub 第二次返回 409
      assertEquals(first.receiptNo(), second.receiptNo());
      assertEquals(SubmitErrorMatrix.Family.CONFLICT,
          SubmitErrorMatrix.forStatus(409).family());
      assertTrue(SubmitErrorMatrix.forStatus(409).reuseReceipt());
      assertEquals("E-SUBMIT-409", SubmitErrorMatrix.forStatus(409).code());
    }
  }

  @Test
  void http422_goesToDeadLetter() throws Exception {
    assertStatus(422, "E-SUBMIT-422");
    SubmitErrorMatrix.Outcome outcome = SubmitErrorMatrix.forStatus(422);
    assertEquals(SubmitErrorMatrix.Family.VALIDATION, outcome.family());
    assertTrue(outcome.deadLetter());
  }

  @Test
  void http429_backsOff() throws Exception {
    assertStatus(429, "E-SUBMIT-429");
    SubmitErrorMatrix.Outcome outcome = SubmitErrorMatrix.forStatus(429);
    assertEquals(SubmitErrorMatrix.Family.RATE_LIMIT, outcome.family());
    assertTrue(outcome.backoffRetry());
  }

  @Test
  void http500_goesToDeadLetter() throws Exception {
    assertStatus(500, "E-SUBMIT-500");
    assertStatus(503, "E-SUBMIT-500");
    assertTrue(SubmitErrorMatrix.forStatus(500).deadLetter());
  }

  @Test
  void timeout_hasDedicatedCode() {
    OutboundClient client = new OutboundClient("http://127.0.0.1:1", "t",
        new ThrowingHttpClient(new HttpTimeoutException("读超时")));
    OutboundClient.SubmitException error = assertThrows(OutboundClient.SubmitException.class,
        () -> client.submit(ORDER));
    assertEquals("E-NET-TIMEOUT", error.errorCode());
    assertEquals(SubmitErrorMatrix.timeout(), error.outcome());
  }

  @Test
  void connectionFailure_hasDedicatedCode() {
    OutboundClient client = new OutboundClient("http://127.0.0.1:1", "t",
        new ThrowingHttpClient(new ConnectException("连接被拒绝")));
    OutboundClient.SubmitException error = assertThrows(OutboundClient.SubmitException.class,
        () -> client.submit(ORDER));
    assertEquals("E-SUBMIT-CONN", error.errorCode());
    assertEquals(SubmitErrorMatrix.connectionFailed(), error.outcome());
  }

  @Test
  void unparsableResponse_goesToDeadLetter() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      server.enqueue(StubHisServer.json(201, "not json at all"));
      OutboundClient.SubmitException error = assertThrows(OutboundClient.SubmitException.class,
          () -> client(server).submit(ORDER));
      assertEquals("E-SUBMIT-PARSE", error.errorCode());
      assertTrue(SubmitErrorMatrix.unparsable().deadLetter());
    }
  }

  @Test
  void matrixCoversTenReplies_andReportMatches() throws Exception {
    List<String> codes = SubmitErrorMatrix.all().stream()
        .map(SubmitErrorMatrix.Outcome::code).collect(Collectors.toList());
    assertTrue(codes.containsAll(List.of("E-AUTH-401", "E-SUBMIT-404", "E-SUBMIT-409",
        "E-SUBMIT-422", "E-SUBMIT-429", "E-SUBMIT-500", "E-NET-TIMEOUT",
        "E-SUBMIT-CONN", "E-SUBMIT-PARSE")));
    assertEquals(SubmitErrorMatrix.renderMarkdown(),
        Files.readString(Path.of("reports/submit-error-matrix.md"), StandardCharsets.UTF_8));
  }

  private static OutboundClient client(StubHisServer server) {
    return new OutboundClient(server.baseUrl(), "test-token", HttpClient.newHttpClient());
  }

  private static void assertStatus(int status, String expectedCode) throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      server.enqueue(StubHisServer.json(status, "{\"message\":\"HIS 拒绝\"}"));
      OutboundClient.SubmitException error = assertThrows(OutboundClient.SubmitException.class,
          () -> client(server).submit(ORDER));
      assertEquals(expectedCode, error.errorCode(),
          "HTTP " + status + " 应映射为 " + expectedCode);
      assertEquals(status, error.status());
    }
  }
}
