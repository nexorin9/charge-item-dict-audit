package com.chaosforge.dictaudit.web;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 本地工作台服务测试：静态 UI + 结论 JSON API，仅回环监听。 */
class LocalWebServerTest {

  @Test
  void servesStaticUiAndFindingsApi(@TempDir Path workDir) throws Exception {
    Files.createDirectories(workDir.resolve("out"));
    Files.writeString(workDir.resolve("out/audit.csv"),
        "\uFEFFcode,name,verdict,basis_rule,basis_clause,source_file,source_row\n"
        + "0101,一般诊察费,duplicate,R1,735号令第三十八条,price_table.xlsx,3\n",
        StandardCharsets.UTF_8);

    LocalWebServer server = new LocalWebServer(0, workDir);
    server.start();
    try {
      HttpClient client = HttpClient.newHttpClient();
      HttpResponse<String> index = client.send(
          HttpRequest.newBuilder(URI.create(server.baseUrl())).build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, index.statusCode());
      assertTrue(index.body().contains("收费项目字典查重系统"));

      HttpResponse<String> findings = client.send(
          HttpRequest.newBuilder(URI.create(server.baseUrl() + "api/findings.json")).build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, findings.statusCode());
      assertTrue(findings.body().contains("\"code\":\"0101\""));
      assertTrue(findings.body().contains("\"sourceRow\":3"));

      HttpResponse<String> traversal = client.send(
          HttpRequest.newBuilder(URI.create(server.baseUrl() + "../etc/passwd")).build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(403, traversal.statusCode());
    } finally {
      server.stop();
    }
  }
}
