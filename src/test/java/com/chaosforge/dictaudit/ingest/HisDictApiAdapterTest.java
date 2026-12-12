package com.chaosforge.dictaudit.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.ingest.support.FakeHttpClient;
import com.chaosforge.dictaudit.ingest.support.SharedFixture;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.Status;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** HIS 正式接口 adapter 的失败路径与分页口径测试。 */
class HisDictApiAdapterTest {

  private static final String BASE = "http://localhost:9";
  private static final String PATH = "/api/v1/charge-items";

  private HisDictApiAdapter adapter(FakeHttpClient client, int size, int retries) {
    return new HisDictApiAdapter(BASE, "test-token", PATH, size, 1000, retries, client);
  }

  @Test
  @DisplayName("401：认证失败带 E-AUTH-401 与检查凭据的中文提示")
  void auth401() throws Exception {
    FakeHttpClient client = new FakeHttpClient(request -> FakeHttpClient.Response.of(401, ""));
    IngestResult result = adapter(client, 20, 0).read();
    assertEquals(1, result.failures().size());
    assertEquals("E-AUTH-401", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("HIS_DICT_TOKEN"));
    assertTrue(result.items().isEmpty(), "认证失败不得返回半截目录还假装成功");
  }

  @Test
  @DisplayName("403：同样按认证失败处理")
  void auth403() throws Exception {
    FakeHttpClient client = new FakeHttpClient(request -> FakeHttpClient.Response.of(403, ""));
    IngestResult result = adapter(client, 20, 0).read();
    assertEquals("E-AUTH-401", result.failures().get(0).errorCode());
  }

  @Test
  @DisplayName("超时：带 E-NET-TIMEOUT 且按配置重试后仍失败")
  void timeout() throws Exception {
    FakeHttpClient client =
        new FakeHttpClient(
            request -> FakeHttpClient.Response.fails(new HttpTimeoutException("read timed out")));
    IngestResult result = adapter(client, 20, 1).read();
    assertEquals("E-NET-TIMEOUT", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("超时"));
    assertEquals(2, client.requests().size(), "重试 1 次应共发出 2 次请求");
  }

  @Test
  @DisplayName("凭据缺失：不发请求，直接落 E-AUTH-401")
  void missingToken() throws Exception {
    FakeHttpClient client =
        new FakeHttpClient(
            request -> {
              throw new AssertionError("未设置 token 时不应发请求");
            });
    IngestResult result =
        new HisDictApiAdapter(BASE, "", PATH, 20, 1000, 0, client).read();
    assertEquals("E-AUTH-401", result.failures().get(0).errorCode());
    assertTrue(client.requests().isEmpty());
  }

  @Test
  @DisplayName("分页：按返回条数小于 size 收尾，Bearer 头与 page/size 参数正确")
  void paginationEndsOnShortPage() throws Exception {
    Map<Integer, String> pages =
        Map.of(
            1, SharedFixture.hisResponse(1, 5),
            2, SharedFixture.hisResponse(2, 5),
            3, SharedFixture.hisResponse(3, 5));
    FakeHttpClient client =
        new FakeHttpClient(
            request -> FakeHttpClient.Response.ok(pages.getOrDefault(pageOf(request), "{\"items\":[]}")));
    IngestResult result = adapter(client, 5, 0).read();
    assertTrue(result.failures().isEmpty(), "分页成功路径不应有失败：" + result.failures());
    assertEquals(12, result.items().size(), "12 条共享样例应全部取回");
    assertEquals(3, client.requests().size(), "5+5+2 共 3 页，第 3 页不足 size 应收尾");
    HttpRequest first = client.requests().get(0);
    assertTrue(first.uri().toString().contains("page=1&size=5"), "URI=" + first.uri());
    assertTrue(first.uri().toString().contains("/api/v1/charge-items"));
    assertEquals("Bearer test-token", first.headers().firstValue("Authorization").orElse(""));
  }

  @Test
  @DisplayName("未知 status：落 UNKNOWN 并计警告，不中断整批")
  void unknownStatusKeepsBatch() throws Exception {
    String body = SharedFixture.hisResponse(1, 20).replaceFirst("\"status\":\"启用\"", "\"status\":\"挂起\"");
    FakeHttpClient client = new FakeHttpClient(request -> FakeHttpClient.Response.ok(body));
    IngestResult result = adapter(client, 20, 0).read();
    assertEquals(12, result.items().size(), "未知状态不应中断整批");
    assertTrue(
        result.items().stream().anyMatch(item -> item.status() == Status.UNKNOWN),
        "应有一条状态为 UNKNOWN");
    assertTrue(
        result.warnings().stream().anyMatch(warning -> warning.contains("挂起") && warning.contains("unknown")));
  }

  @Test
  @DisplayName("报文不可读：非法 JSON 落 E-READ-001，不静默返回空目录")
  void malformedJson() throws Exception {
    FakeHttpClient client =
        new FakeHttpClient(request -> FakeHttpClient.Response.ok("{不是 JSON"));
    IngestResult result = adapter(client, 20, 0).read();
    assertEquals("E-READ-001", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("JSON"));
  }

  @Test
  @DisplayName("脏行：缺项目编码的条目进失败清单并带 E-READ-002")
  void dirtyRowMissingCode() throws Exception {
    String body = SharedFixture.hisResponse(1, 20).replaceFirst("\"code\":\"010101000\"", "\"code\":\"\"");
    FakeHttpClient client = new FakeHttpClient(request -> FakeHttpClient.Response.ok(body));
    IngestResult result = adapter(client, 20, 0).read();
    assertEquals(11, result.items().size());
    assertEquals(1, result.failures().size());
    assertEquals("E-READ-002", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("项目编码"));
  }

  @Test
  @DisplayName("5xx：服务端错误有中文失败原因，不伪装成成功")
  void serverError() throws Exception {
    FakeHttpClient client =
        new FakeHttpClient(request -> FakeHttpClient.Response.of(500, "internal error"));
    IngestResult result = adapter(client, 20, 0).read();
    assertFalse(result.items().isEmpty() && result.failures().isEmpty());
    assertEquals(1, result.failures().size());
    assertTrue(result.failures().get(0).reason().contains("HTTP 500"));
  }

  @Test
  @DisplayName("响应条数与页码不符：记警告而非静默截断")
  void countMismatchWarning() throws Exception {
    String body =
        "{\"version\":\"2024年版\",\"total\":99,\"items\":["
            + "{\"code\":\"010101001\",\"name\":\"一般诊察费\",\"status\":\"启用\"},"
            + "{\"code\":\"010101002\",\"name\":\"住院诊察费\",\"status\":\"启用\"}]}";
    FakeHttpClient client =
        new FakeHttpClient(
            request -> {
              if (pageOf(request) > 1) {
                return FakeHttpClient.Response.ok("{\"total\":99,\"items\":[]}");
              }
              return FakeHttpClient.Response.ok(body);
            });
    IngestResult result = adapter(client, 2, 0).read();
    assertTrue(
        result.warnings().stream().anyMatch(warning -> warning.contains("响应条数与页码不符")));
    assertEquals(2, result.items().size());
  }

  @Test
  @DisplayName("产出可被 Conformance 读取：条目为统一 ChargeItem")
  void readableByConformance() throws Exception {
    String body = SharedFixture.hisResponse(1, 20);
    FakeHttpClient client = new FakeHttpClient(request -> FakeHttpClient.Response.ok(body));
    List<ChargeItem> items = adapter(client, 20, 0).listItems();
    assertEquals(12, items.size());
    assertEquals("010101000", items.get(0).code());
    assertEquals("2024年版", items.get(0).source().sourceVersion());
  }

  private static int pageOf(HttpRequest request) {
    String uri = request.uri().toString();
    String fragment = uri.substring(uri.indexOf("page=") + 5);
    return Integer.parseInt(fragment.substring(0, fragment.indexOf('&')));
  }
}
