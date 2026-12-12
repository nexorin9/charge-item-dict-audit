package com.chaosforge.dictaudit.submit;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 测试替身：本地 stub HIS 端点，只用于断言真实出站协议形状与错误分流。
 *
 * <p>不进入产品代码；默认行为会记住幂等键并对重复请求返回 409 与原回执，
 * 与真实 HIS 的幂等约定一致。
 */
final class StubHisServer implements AutoCloseable {

  /** stub 应答。 */
  static final class Response {
    final int status;
    final String body;

    Response(int status, String body) {
      this.status = status;
      this.body = body;
    }
  }

  /** 服务端看到的请求。 */
  static final class RecordedRequest {
    final String method;
    final String path;
    final Map<String, String> headers;
    final String body;

    RecordedRequest(HttpExchange exchange, String body) {
      this.method = exchange.getRequestMethod();
      this.path = exchange.getRequestURI().toString();
      this.headers = new LinkedHashMap<>();
      exchange.getRequestHeaders().forEach((key, values) ->
          headers.put(key, values == null || values.isEmpty() ? "" : values.get(0)));
      this.body = body;
    }

    String header(String name) {
      for (Map.Entry<String, String> e : headers.entrySet()) {
        if (e.getKey().equalsIgnoreCase(name)) {
          return e.getValue();
        }
      }
      return null;
    }
  }

  private static final String ACCEPTED_BODY_TEMPLATE =
      "{\"receipt_no\":\"%s\",\"status\":\"pending_review\","
          + "\"review_url\":\"%s/review/%s\",\"accepted_at\":\"%s\"}";

  private final HttpServer server;
  private final ExecutorService executor;
  private final AtomicInteger receiptSeq = new AtomicInteger();
  private final Map<String, String> seenKeys = new LinkedHashMap<>();
  private final Deque<Response> scripted = new ArrayDeque<>();
  private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();

  StubHisServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", this::handle);
    executor = Executors.newFixedThreadPool(2, runnable -> {
      Thread thread = new Thread(runnable, "stub-his");
      thread.setDaemon(true);
      return thread;
    });
    server.setExecutor(executor);
    server.start();
  }

  String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  List<RecordedRequest> requests() {
    return new ArrayList<>(requests);
  }

  int requestCount() {
    return requests.size();
  }

  void enqueue(Response... responses) {
    synchronized (scripted) {
      for (Response response : responses) {
        scripted.addLast(response);
      }
    }
  }

  static Response accepted() {
    int seq = RECEIPT_SEQ.incrementAndGet();
    String receiptNo = "RC-" + seq;
    return new Response(201, String.format(ACCEPTED_BODY_TEMPLATE, receiptNo,
        "http://127.0.0.1:1/his", receiptNo, Instant.parse("2026-01-02T03:04:05Z")));
  }

  private static final AtomicInteger RECEIPT_SEQ = new AtomicInteger();

  static Response json(int status, String body) {
    return new Response(status, body);
  }

  private void handle(HttpExchange exchange) throws IOException {
    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    RecordedRequest recorded = new RecordedRequest(exchange, body);
    requests.add(recorded);

    Response response;
    synchronized (scripted) {
      response = scripted.pollFirst();
    }
    if (response == null) {
      response = defaultResponse(recorded);
    } else if (response.status >= 200 && response.status <= 299) {
      // 脚本化的成功应答也要记住幂等键，后续重复请求按 409 复用同一回执
      remember(recorded, response);
    }
    byte[] bytes = response.body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
    exchange.sendResponseHeaders(response.status, bytes.length);
    try (var out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }

  private synchronized Response defaultResponse(RecordedRequest request) {
    String key = request.header("Idempotency-Key");
    if (key != null && seenKeys.containsKey(key)) {
      // 幂等重复：回执号必须与第一次完全一致
      return new Response(409, seenKeys.get(key));
    }
    Response response = accepted();
    remember(request, response);
    return response;
  }

  private synchronized void remember(RecordedRequest request, Response response) {
    String key = request.header("Idempotency-Key");
    if (key != null) {
      seenKeys.put(key, response.body);
    }
  }

  @Override
  public void close() {
    server.stop(0);
    executor.shutdownNow();
  }
}
