package com.chaosforge.dictaudit.submit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Action;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 出站协议契约：路径、Bearer 头、幂等键头、body 字段、凭据位、409、响应解析、环境隔离。 */
class OutboundClientTest {

  private static final String PATH = "/api/v1/charge-item-dict/changes";

  @Test
  void postContract_pathHeadersAndBodyFields() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      ChangeOrder order = SubmitFixtures.checked("B-1", "010101001", Action.MERGE, "010101002");
      OutboundClient client = new OutboundClient(server.baseUrl(), "test-token",
          HttpClient.newHttpClient());

      Receipt receipt = client.submit(order);
      assertEquals("pending_review", receipt.status());
      assertNotNull(receipt.acceptedAt());

      List<StubHisServer.RecordedRequest> requests = server.requests();
      assertEquals(1, requests.size());
      StubHisServer.RecordedRequest request = requests.get(0);
      assertEquals("POST", request.method);
      assertEquals(PATH, request.path);
      assertEquals("Bearer test-token", request.header("Authorization"));
      assertEquals(Idempotency.key("B-1", "merge", "010101001", "010101002", "R1"),
          request.header("Idempotency-Key"));

      String body = request.body;
      assertTrue(body.startsWith("{") && body.endsWith("}"));
      assertTrue(body.contains("\"batch_id\":\"B-1\""), body);
      assertTrue(body.contains("\"change_ref\":\"CHG-010101001\""), body);
      assertTrue(body.contains("\"code\":\"010101001\""), body);
      assertTrue(body.contains("\"code_keep\":\"010101001\""), body);
      assertTrue(body.contains("\"action\":\"merge\""), body);
      assertTrue(body.contains("\"target_code\":\"010101002\""), body);
      assertTrue(body.contains("\"basis_rule\":\"R1\""), body);
      assertTrue(body.contains("\"basis_source\":\""), body);
      assertTrue(body.contains("\"source_file\":\"价表-2024.xlsx\""), body);
      assertTrue(body.contains("\"source_row\":12"), body);
      assertTrue(body.contains("\"operator_confirmed\":true"), body);
      assertTrue(body.contains("\"submitted_at\":\"" + SubmitFixtures.CHECKED_AT + "\""), body);
      // 12 个出站字段一个不少
      assertEquals(12, countKeys(body), body);
    }
  }

  @Test
  void missingCredentials_failsBeforeSendingAnyRequest() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      ChangeOrder order = SubmitFixtures.checked("B-1", "010101001", Action.MERGE, "010101002");

      OutboundClient.SubmitException missingUrl = assertThrows(
          OutboundClient.SubmitException.class,
          () -> new OutboundClient(null, "test-token", HttpClient.newHttpClient()).submit(order));
      assertEquals("E-AUTH-401", missingUrl.errorCode());
      assertTrue(missingUrl.getMessage().contains("HIS_DICT_BASE_URL"), missingUrl.getMessage());

      OutboundClient.SubmitException missingToken = assertThrows(
          OutboundClient.SubmitException.class,
          () -> new OutboundClient(server.baseUrl(), "  ", HttpClient.newHttpClient()).submit(order));
      assertEquals("E-AUTH-401", missingToken.errorCode());
      assertTrue(missingToken.getMessage().contains("HIS_DICT_TOKEN"), missingToken.getMessage());

      // 凭据缺失时一个请求都不发出
      assertEquals(0, server.requestCount());
    }
  }

  @Test
  void conflict_reusesOriginalReceipt() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      ChangeOrder order = SubmitFixtures.checked("B-1", "010101001", Action.MERGE, "010101002");
      OutboundClient client = new OutboundClient(server.baseUrl(), "test-token",
          HttpClient.newHttpClient());

      Receipt first = client.submit(order);
      Receipt duplicate = client.submit(order);
      assertEquals(first.receiptNo(), duplicate.receiptNo());
      assertEquals(first.reviewUrl(), duplicate.reviewUrl());
      assertEquals(2, server.requestCount());
      assertEquals(server.requests().get(0).header("Idempotency-Key"),
          server.requests().get(1).header("Idempotency-Key"));
    }
  }

  @Test
  void responseMissingField_failsWithoutGuessing() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      server.enqueue(StubHisServer.json(201,
          "{\"receipt_no\":\"RC-1\",\"status\":\"pending_review\",\"review_url\":\"u\"}"));
      ChangeOrder order = SubmitFixtures.checked("B-1", "010101001", Action.MERGE, "010101002");
      OutboundClient client = new OutboundClient(server.baseUrl(), "test-token",
          HttpClient.newHttpClient());

      OutboundClient.SubmitException error = assertThrows(OutboundClient.SubmitException.class,
          () -> client.submit(order));
      assertEquals("E-SUBMIT-PARSE", error.errorCode());
      assertTrue(error.getMessage().contains("accepted_at"), error.getMessage());
    }
  }

  @Test
  void responseBadTime_failsWithoutGuessing() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      server.enqueue(StubHisServer.json(201,
          "{\"receipt_no\":\"RC-1\",\"status\":\"pending_review\",\"review_url\":\"u\","
              + "\"accepted_at\":\"昨天\"}"));
      ChangeOrder order = SubmitFixtures.checked("B-1", "010101001", Action.MERGE, "010101002");
      OutboundClient client = new OutboundClient(server.baseUrl(), "test-token",
          HttpClient.newHttpClient());

      OutboundClient.SubmitException error = assertThrows(OutboundClient.SubmitException.class,
          () -> client.submit(order));
      assertEquals("E-SUBMIT-PARSE", error.errorCode());
    }
  }

  @Test
  void productCode_hasNoHardcodedUrlOrToken() throws IOException {
    // 只扫描写回模块自身的产品代码：其他模块由各自负责，测试替身地址只允许出现在测试层
    Path sources = Path.of("src/main/java/com/chaosforge/dictaudit/submit");
    assertTrue(Files.isDirectory(sources));
    StringBuilder offending = new StringBuilder();
    try (Stream<Path> paths = Files.walk(sources)) {
      for (Path path : paths.filter(p -> p.toString().endsWith(".java")).toList()) {
        String text = Files.readString(path, StandardCharsets.UTF_8);
        if (text.contains("http://") || text.contains("https://")) {
          offending.append(path).append(" 含硬编码 URL\n");
        }
        if (text.contains("test-token")) {
          offending.append(path).append(" 含硬编码口令\n");
        }
      }
    }
    assertEquals("", offending.toString());

    String clientSource = Files.readString(
        sources.resolve("OutboundClient.java"),
        StandardCharsets.UTF_8);
    assertTrue(clientSource.contains("hisDictBaseUrl()"));
    assertTrue(clientSource.contains("hisDictToken()"));
    assertTrue(clientSource.contains("\"Bearer \" + token.trim()"));
    assertFalse(clientSource.contains("127.0.0.1"));
  }

  private static int countKeys(String body) {
    int count = 0;
    for (String key : List.of("batch_id", "change_ref", "code", "code_keep", "action",
        "target_code", "basis_rule", "basis_source", "source_file", "source_row",
        "operator_confirmed", "submitted_at")) {
      if (body.contains("\"" + key + "\":")) {
        count++;
      }
    }
    return count;
  }
}
