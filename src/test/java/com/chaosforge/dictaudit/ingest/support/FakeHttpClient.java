package com.chaosforge.dictaudit.ingest.support;

import java.io.IOException;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.Authenticator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

/**
 * HttpClient 测试替身（只在测试层）。
 *
 * <p>按请求返回预设响应，可注入超时/网络异常，并记录实际发出的 URI 与 Authorization 头，
 * 用来断言分页参数与 Bearer 凭据确实发出去了。
 */
public final class FakeHttpClient extends HttpClient {

  /** 预设响应。 */
  public static final class Response {
    private final int status;
    private final String body;
    private final IOException failure;

    private Response(int status, String body, IOException failure) {
      this.status = status;
      this.body = body;
      this.failure = failure;
    }

    public static Response ok(String body) {
      return new Response(200, body, null);
    }

    public static Response of(int status, String body) {
      return new Response(status, body, null);
    }

    public static Response fails(IOException failure) {
      return new Response(0, null, failure);
    }
  }

  private final Function<HttpRequest, Response> responder;
  private final List<HttpRequest> requests = new ArrayList<>();

  public FakeHttpClient(Function<HttpRequest, Response> responder) {
    this.responder = responder;
  }

  /** @return 实际发出的请求（按调用顺序） */
  public List<HttpRequest> requests() {
    return List.copyOf(requests);
  }

  @Override
  public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
      throws IOException, InterruptedException {
    requests.add(request);
    Response response = responder.apply(request);
    if (response.failure != null) {
      throw response.failure;
    }
    @SuppressWarnings("unchecked")
    T body = (T) (Object) response.body;
    return (HttpResponse<T>) new FakeResponse<>(request, response.status, body);
  }

  @Override
  public <T> CompletableFuture<HttpResponse<T>> sendAsync(
      HttpRequest request, HttpResponse.BodyHandler<T> handler) {
    try {
      return CompletableFuture.completedFuture(send(request, handler));
    } catch (IOException | InterruptedException e) {
      if (e instanceof InterruptedException) {
        Thread.currentThread().interrupt();
      }
      return CompletableFuture.failedFuture(e);
    }
  }

  private static final class FakeResponse<T> implements HttpResponse<T> {
    private final HttpRequest request;
    private final int status;
    private final T body;

    private FakeResponse(HttpRequest request, int status, T body) {
      this.request = request;
      this.status = status;
      this.body = body;
    }

    @Override public int statusCode() { return status; }
    @Override public HttpRequest request() { return request; }
    @Override public Optional<HttpResponse<T>> previousResponse() { return Optional.empty(); }
    @Override public T body() { return body; }
    @Override public HttpHeaders headers() { return HttpHeaders.of(Map.of(), (a, b) -> true); }
    @Override public Optional<javax.net.ssl.SSLSession> sslSession() { return Optional.empty(); }
    @Override public URI uri() { return request.uri(); }
    @Override public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
  }

  @Override
  public <T> CompletableFuture<HttpResponse<T>> sendAsync(
      HttpRequest request,
      HttpResponse.BodyHandler<T> handler,
      HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
    return sendAsync(request, handler);
  }

  @Override public Optional<Authenticator> authenticator() { return Optional.empty(); }
  @Override public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
  @Override public Optional<Duration> connectTimeout() { return Optional.of(Duration.ofMillis(5000)); }
  @Override public Redirect followRedirects() { return Redirect.NEVER; }
  @Override public Optional<ProxySelector> proxy() { return Optional.empty(); }
  @Override public SSLContext sslContext() { throw new UnsupportedOperationException("测试替身不提供 SSLContext"); }
  @Override public SSLParameters sslParameters() { return new SSLParameters(); }
  @Override public Optional<Executor> executor() { return Optional.empty(); }
  @Override public Version version() { return Version.HTTP_1_1; }
}
