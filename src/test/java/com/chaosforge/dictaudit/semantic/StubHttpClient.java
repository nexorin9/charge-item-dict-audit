package com.chaosforge.dictaudit.semantic;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;

/**
 * 测试替身 HttpClient：只在测试层存在，业务代码不 import 任何厂商 SDK。
 * 可注入响应序列（含抛异常以模拟超时/拒连），并记录每次请求供协议形状断言。
 */
final class StubHttpClient extends HttpClient {

  interface Response {
    int status() throws IOException;

    String body() throws IOException;
  }

  static Response response(int status, String body) {
    return new Response() {
      @Override public int status() { return status; }
      @Override public String body() { return body; }
    };
  }

  interface Responder {
    Response respond(HttpRequest request) throws IOException;
  }

  private final Responder responder;
  private final List<HttpRequest> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
  private final List<String> bodies = new java.util.concurrent.CopyOnWriteArrayList<>();

  StubHttpClient(Responder responder) {
    this.responder = responder;
  }

  List<HttpRequest> requests() {
    return Collections.unmodifiableList(requests);
  }

  List<String> bodies() {
    return Collections.unmodifiableList(bodies);
  }

  int callCount() {
    return requests.size();
  }

  @Override
  public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
      throws IOException, InterruptedException {
    requests.add(request);
    bodies.add(request.bodyPublisher()
        .map(publisher -> {
          StringBuilder sb = new StringBuilder();
          try {
            publisher.subscribe(new java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer>() {
              @Override public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
              }

              @Override public void onNext(java.nio.ByteBuffer item) {
                byte[] bytes = new byte[item.remaining()];
                item.get(bytes);
                sb.append(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
              }

              @Override public void onError(Throwable throwable) {
                // 测试替身内不传播订阅错误
              }

              @Override public void onComplete() {
                // 请求体已在 onNext 中收集完整
              }
            });
          } catch (RuntimeException e) {
            throw new IllegalStateException(e);
          }
          return sb.toString();
        })
        .orElse(""));
    Response response = responder.respond(request);
    return cast(new StubResponse(request, response.status(), response.body()));
  }

  @Override
  public <T> CompletableFuture<HttpResponse<T>> sendAsync(
      HttpRequest request, HttpResponse.BodyHandler<T> handler) {
    try {
      return CompletableFuture.completedFuture(send(request, handler));
    } catch (IOException | InterruptedException e) {
      return CompletableFuture.failedFuture(e);
    }
  }

  @Override
  public <T> CompletableFuture<HttpResponse<T>> sendAsync(
      HttpRequest request, HttpResponse.BodyHandler<T> handler,
      HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
    return sendAsync(request, handler);
  }

  @SuppressWarnings("unchecked")
  private static <T> HttpResponse<T> cast(HttpResponse<String> response) {
    return (HttpResponse<T>) response;
  }

  @Override public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
  @Override public Optional<Duration> connectTimeout() { return Optional.of(Duration.ofSeconds(5)); }
  @Override public Redirect followRedirects() { return Redirect.NEVER; }
  @Override public Optional<ProxySelector> proxy() { return Optional.empty(); }
  @Override public SSLContext sslContext() { return null; }
  @Override public SSLParameters sslParameters() { return null; }
  @Override public Optional<Authenticator> authenticator() { return Optional.empty(); }
  @Override public Version version() { return Version.HTTP_1_1; }
  @Override public Optional<Executor> executor() { return Optional.empty(); }

  private static final class StubResponse implements HttpResponse<String> {
    private final HttpRequest request;
    private final int status;
    private final String body;

    StubResponse(HttpRequest request, int status, String body) {
      this.request = request;
      this.status = status;
      this.body = body;
    }

    @Override public int statusCode() { return status; }
    @Override public HttpRequest request() { return request; }
    @Override public Optional<HttpResponse<String>> previousResponse() { return Optional.empty(); }
    @Override public HttpHeaders headers() {
      Map<String, List<String>> map = new LinkedHashMap<>();
      map.put("content-type", List.of("application/json"));
      return HttpHeaders.of(map, (name, value) -> true);
    }

    @Override public String body() { return body; }
    @Override public Optional<SSLSession> sslSession() { return Optional.empty(); }
    @Override public URI uri() { return request.uri(); }
    @Override public Version version() { return Version.HTTP_1_1; }
  }

  /** @return 一个合法的结构化响应体 */
  static String validResponse(String verdict) {
    String content = "{\"verdict\":" + JsonKit.quote(verdict)
        + ",\"reason\":\"内涵一致\",\"basis_clause\":\"国务院令第735号 第三十八条第（三）项\","
        + "\"basis_rows\":[{\"source_file\":\"价表.xlsx\",\"source_row\":12},"
        + "{\"source_file\":\"价表.xlsx\",\"source_row\":13}],"
        + "\"refusal_reason\":\"\"}";
    return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":"
        + JsonKit.quote(content) + "}}]}";
  }

  static String unknownResponse() {
    String content = "{\"verdict\":\"unknown\",\"reason\":\"判不了\","
        + "\"basis_clause\":\"\",\"basis_rows\":[],"
        + "\"refusal_reason\":\"内涵为空，禁止语义判定\"}";
    return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":"
        + JsonKit.quote(content) + "}}]}";
  }
}
