package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.chaosforge.dictaudit.config.AppConfig;
import com.chaosforge.dictaudit.model.Verdict;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleModelGatewayTest {

  private final CandidatePair pair = Fixture.pair("1101", "血常规检验", "含全血细胞计数",
      "1102", "血常规检查", "含全血细胞计数");

  @Test
  void 两个不同baseUrl都跑通同一套协议形状() {
    for (String baseUrl : new String[] {"http://127.0.0.1:18001", "http://127.0.0.1:18002"}) {
      StubHttpClient client = new StubHttpClient(
          request -> StubHttpClient.response(200, StubHttpClient.validResponse("duplicate")));
      OpenAiCompatibleModelGateway gateway = new OpenAiCompatibleModelGateway(
          client, baseUrl, "test-model", "test-key", 5, 1, 0.0, 512, 20, new ModelCallAudit());

      Judgement judgement = gateway.judge(pair, "v1");

      assertEquals(Verdict.DUPLICATE, judgement.verdict());
      assertEquals(1, client.callCount());
      String uri = client.requests().get(0).uri().toString();
      assertTrue(uri.startsWith(baseUrl + "/v1/chat/completions"));
      assertEquals("POST", client.requests().get(0).method());
      assertEquals("Bearer test-key",
          client.requests().get(0).headers().firstValue("Authorization").orElse(""));
      String body = client.bodies().get(0);
      assertTrue(body.contains("\"messages\""));
      assertTrue(body.contains("\"response_format\""));
      assertTrue(body.contains("json_schema"));
      assertTrue(body.contains("\"temperature\":0.0"));
      assertTrue(body.contains("\"max_tokens\":512"));
      assertTrue(body.contains("duplicate"));
      assertTrue(body.contains("contained"));
      assertTrue(body.contains("unrelated"));
      assertTrue(body.contains("unknown"));
      assertEquals(2, judgement.basisSources().size());
      assertEquals("OpenAI-compatible", gateway.name());
      assertNotNull(gateway.audit().byRequestId(judgement.requestId()));
    }
  }

  @Test
  void http401与429与5xx分别分类并按上限退避重试() {
    assertHttpFailure(401, "E-AUTH-401", 1);
    assertHttpFailure(429, "E-SUBMIT-429", 2);
    assertHttpFailure(500, "E-SUBMIT-500", 1);
  }

  private void assertHttpFailure(int status, String errorCode, int maxRetries) {
    StubHttpClient client = new StubHttpClient(
        request -> StubHttpClient.response(status, "{}"));
    OpenAiCompatibleModelGateway gateway = new OpenAiCompatibleModelGateway(
        client, "http://127.0.0.1:18003", "m", null, 5, maxRetries, 0.0, 256, 20,
        new ModelCallAudit());
    Judgement judgement = gateway.judge(pair, "v1");
    assertEquals(Verdict.UNKNOWN, judgement.verdict());
    assertEquals(maxRetries, judgement.retries());
    assertEquals(maxRetries + 1, client.callCount());
    assertTrue(judgement.refusalReason().contains(errorCode));
    assertTrue(judgement.rejected());
    assertEquals(1, gateway.audit().size());
    assertEquals(errorCode, gateway.audit().all().get(0).errorCode());
  }

  @Test
  void 超时与拒连走网络错误码并判unknown() {
    StubHttpClient timeoutClient = new StubHttpClient(request -> {
      throw new HttpTimeoutException("模拟超时");
    });
    OpenAiCompatibleModelGateway timeoutGateway = new OpenAiCompatibleModelGateway(
        timeoutClient, "http://127.0.0.1:18004", "m", null, 1, 1, 0.0, 256, 20,
        new ModelCallAudit());
    Judgement timeout = timeoutGateway.judge(pair, "v1");
    assertEquals(Verdict.UNKNOWN, timeout.verdict());
    assertTrue(timeout.refusalReason().contains("E-NET-TIMEOUT"));
    assertEquals(2, timeoutClient.callCount());

    StubHttpClient refuseClient = new StubHttpClient(request -> {
      throw new ConnectException("模拟拒连");
    });
    OpenAiCompatibleModelGateway refuseGateway = new OpenAiCompatibleModelGateway(
        refuseClient, "http://127.0.0.1:18004", "m", null, 1, 0, 0.0, 256, 20,
        new ModelCallAudit());
    Judgement refused = refuseGateway.judge(pair, "v1");
    assertTrue(refused.refusalReason().contains("E-MODEL-UNREACH"));
    assertEquals(1, refuseClient.callCount());
  }

  @Test
  void 截断响应与schema不合格重试一次后判unknown() {
    String truncated = "{\"choices\":[{\"message\":{\"content\":\"{\\\"verdict\\\":\"";
    StubHttpClient client = new StubHttpClient(request -> StubHttpClient.response(200, truncated));
    OpenAiCompatibleModelGateway gateway = new OpenAiCompatibleModelGateway(
        client, "http://127.0.0.1:18005", "m", null, 5, 2, 0.0, 256, 20, new ModelCallAudit());
    Judgement judgement = gateway.judge(pair, "v1");
    assertEquals(Verdict.UNKNOWN, judgement.verdict());
    assertEquals(1, judgement.retries());
    assertEquals(2, client.callCount());
    assertEquals("E-MODEL-SCHEMA", gateway.audit().all().get(0).errorCode());

    String badEnum = "{\"choices\":[{\"message\":{\"content\":\"{\\\"verdict\\\":\\\"maybe\\\"}\"}}]}";
    StubHttpClient enumClient = new StubHttpClient(
        request -> StubHttpClient.response(200, badEnum));
    OpenAiCompatibleModelGateway enumGateway = new OpenAiCompatibleModelGateway(
        enumClient, "http://127.0.0.1:18006", "m", null, 5, 2, 0.0, 256, 20,
        new ModelCallAudit());
    assertEquals(Verdict.UNKNOWN, enumGateway.judge(pair, "v1").verdict());
    assertEquals(2, enumClient.callCount());
  }

  @Test
  void 连续失败达到阈值后熔断本批次不再调模型() {
    StubHttpClient client = new StubHttpClient(request -> StubHttpClient.response(503, "{}"));
    OpenAiCompatibleModelGateway gateway = new OpenAiCompatibleModelGateway(
        client, "http://127.0.0.1:18007", "m", null, 5, 0, 0.0, 256, 2, new ModelCallAudit());
    gateway.judge(pair, "v1");
    assertFalse(gateway.circuitOpen());
    gateway.judge(pair, "v1");
    assertTrue(gateway.circuitOpen());
    Judgement skipped = gateway.judge(pair, "v1");
    assertEquals(Verdict.UNKNOWN, skipped.verdict());
    assertTrue(skipped.refusalReason().contains("熔断"));
    assertEquals(2, client.callCount());
    assertEquals(1, gateway.circuitSkipped());
  }

  @Test
  void 缺配置时中文错误点名环境变量() {
    assumeTrue(System.getenv("MODEL_BASE_URL") == null
        && System.getenv("MODEL_NAME") == null, "环境变量已配置时跳过缺配置断言");
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> new OpenAiCompatibleModelGateway());
    assertTrue(error.getMessage().contains("MODEL_BASE_URL"));
    assertTrue(error.getMessage().contains("MODEL_NAME"));
    assertTrue(error.getMessage().contains("模型配置缺失"));
    assertTrue(error.getMessage().contains("E-MODEL-CONFIG"));
    assertNotNull(AppConfig.get());
  }

  @Test
  void 简单构造器仅注入HttpClient与baseUrl与model也可工作() {
    StubHttpClient client = new StubHttpClient(
        request -> StubHttpClient.response(200, StubHttpClient.unknownResponse()));
    OpenAiCompatibleModelGateway gateway =
        new OpenAiCompatibleModelGateway(client, "http://127.0.0.1:18008/", "m");
    Judgement judgement = gateway.judge(pair, "v1");
    assertEquals(Verdict.UNKNOWN, judgement.verdict());
    assertTrue(judgement.refusalReason().contains("禁止语义判定"));
    assertTrue(judgement.rejected());
    assertTrue(client.requests().get(0).uri().toString()
        .startsWith("http://127.0.0.1:18008/v1/chat/completions"));
  }
}
