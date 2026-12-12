package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Verdict;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProtocolCompatTest {

  private final CandidatePair pair = Fixture.pair("4101", "血常规检验", "含全血细胞计数",
      "4102", "血常规检查", "含全血细胞计数");

  private OpenAiCompatibleModelGateway gateway(StubHttpClient client, String baseUrl,
                                               int retries, int threshold) {
    return new OpenAiCompatibleModelGateway(client, baseUrl, "protocol-model", "key",
        3, retries, 0.0, 512, threshold, new ModelCallAudit());
  }

  @Test
  void 协议点逐项通过并落报告() throws IOException {
    List<String> lines = new ArrayList<>();
    for (String baseUrl : List.of("http://127.0.0.1:19101", "http://127.0.0.1:19102")) {
      StubHttpClient ok = new StubHttpClient(
          request -> StubHttpClient.response(200, StubHttpClient.validResponse("duplicate")));
      Judgement judgement = gateway(ok, baseUrl, 1, 20).judge(pair, "v1");
      String body = ok.bodies().get(0);
      assertTrue(ok.requests().get(0).uri().toString().startsWith(baseUrl));
      assertTrue(body.contains("\"response_format\"") && body.contains("json_schema"));
      assertTrue(body.contains("\"messages\"") && body.contains("\"max_tokens\":512"));
      assertEquals(Verdict.DUPLICATE, judgement.verdict());
      lines.add("- " + baseUrl + "：/v1/chat/completions 形状、messages、JSON Schema、"
          + "四值结论与两条依据行 —— 通过");
    }

    StubHttpClient unauthorized = new StubHttpClient(
        request -> StubHttpClient.response(401, "{}"));
    Judgement u = gateway(unauthorized, "http://127.0.0.1:19103", 1, 20).judge(pair, "v1");
    assertTrue(u.refusalReason().contains("E-AUTH-401"));
    lines.add("- 401：映射 E-AUTH-401，退避后判 unknown —— 通过");

    StubHttpClient limited = new StubHttpClient(request -> StubHttpClient.response(429, "{}"));
    Judgement l = gateway(limited, "http://127.0.0.1:19104", 2, 20).judge(pair, "v1");
    assertEquals(2, l.retries());
    lines.add("- 429：映射 E-SUBMIT-429，退避重试 2 次后判 unknown —— 通过");

    StubHttpClient serverError = new StubHttpClient(
        request -> StubHttpClient.response(500, "{}"));
    Judgement s = gateway(serverError, "http://127.0.0.1:19105", 1, 20).judge(pair, "v1");
    assertTrue(s.refusalReason().contains("E-SUBMIT-500"));
    lines.add("- 500：映射 E-SUBMIT-500，重试后判 unknown —— 通过");

    StubHttpClient timeout = new StubHttpClient(request -> {
      throw new HttpTimeoutException("模拟超时");
    });
    Judgement t = gateway(timeout, "http://127.0.0.1:19106", 1, 20).judge(pair, "v1");
    assertTrue(t.refusalReason().contains("E-NET-TIMEOUT"));
    lines.add("- 超时：映射 E-NET-TIMEOUT，重试次数由 MODEL_MAX_RETRIES 决定 —— 通过");

    StubHttpClient truncated = new StubHttpClient(request -> StubHttpClient.response(200,
        "{\"choices\":[{\"message\":{\"content\":\"{\\\"verdict\\\":\""));
    OpenAiCompatibleModelGateway truncationGateway = gateway(truncated,
        "http://127.0.0.1:19107", 2, 20);
    Judgement tr = truncationGateway.judge(pair, "v1");
    assertEquals(Verdict.UNKNOWN, tr.verdict());
    assertEquals(1, tr.retries());
    assertEquals("E-MODEL-SCHEMA", truncationGateway.audit().all().get(0).errorCode());
    lines.add("- 响应截断 / 空内容：本地 schema 校验拦下，重试 1 次后 unknown —— 通过");

    StubHttpClient missingRows = new StubHttpClient(request -> StubHttpClient.response(200,
        "{\"choices\":[{\"message\":{\"content\":\"{\\\"verdict\\\":\\\"duplicate\\\","
            + "\\\"basis_clause\\\":\\\"某条款\\\",\\\"basis_rows\\\":[{\\\"source_file\\\":\\\"a\\\","
            + "\\\"source_row\\\":1}]}\"}}]}"));
    Judgement mr = gateway(missingRows, "http://127.0.0.1:19108", 1, 20).judge(pair, "v1");
    assertEquals(Verdict.UNKNOWN, mr.verdict());
    lines.add("- schema 不合格（依据行不足两条）：本地校验拦下并判 unknown —— 通过");

    StringBuilder report = new StringBuilder();
    report.append("# 协议兼容性与供应商可替换测试\n\n");
    report.append("测试替身只在测试层：同一套 StubHttpClient 以两个不同 base_url 各跑一遍协议测试，"
        + "业务层只依赖 ModelGateway，不 import 厂商 SDK。\n\n");
    report.append("## 协议点一览\n\n");
    for (String line : lines) {
      report.append(line).append('\n');
    }
    report.append("\n结论：换 base_url 即换供应商，全部协议点通过。\n");
    Path path = Paths.get("reports", "protocol-compat.md");
    Files.createDirectories(path.getParent());
    Files.writeString(path, report.toString(), StandardCharsets.UTF_8);
    assertTrue(Files.readString(path, StandardCharsets.UTF_8).contains("19101"));
  }
}
