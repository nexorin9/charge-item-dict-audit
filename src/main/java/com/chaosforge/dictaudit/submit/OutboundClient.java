package com.chaosforge.dictaudit.submit;

import com.chaosforge.dictaudit.config.AppConfig;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 出站客户端：向院内 HIS 字典维护接口提交待审《字典调整单》。
 *
 * <p>真实协议形状固定（路径、Bearer 头、幂等键头、body 字段、回执四字段），
 * 不因测试替身改变。凭据只从环境变量经 {@link AppConfig} 读取；注入构造器仅用于测试
 * 替换网络端点，产品代码内无硬编码地址或口令。凭据缺失时请求发出前即抛中文错，
 * 既不发空凭据请求，也不静默跳过。
 */
public final class OutboundClient {

  private final String baseUrl;
  private final String token;
  private final String changePath;
  private final HttpClient httpClient;
  private final int connectTimeoutMs;

  /** 生产构造器：端点、凭据、超时全部来自环境变量，代码内无字面量。 */
  public OutboundClient() {
    this(AppConfig.get().hisDictBaseUrl(), AppConfig.get().hisDictToken(),
        AppConfig.get().hisChangePath(), AppConfig.get().connectTimeoutMs(),
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(AppConfig.get().connectTimeoutMs()))
            .build());
  }

  /** 测试替身构造器：可注入 baseUrl / token / HttpClient，协议形状不变。 */
  public OutboundClient(String baseUrl, String token, HttpClient httpClient) {
    this(baseUrl, token, AppConfig.get().hisChangePath(), AppConfig.get().connectTimeoutMs(),
        httpClient);
  }

  /** 全量注入构造器（含路径与超时），便于测试协议细节。 */
  public OutboundClient(String baseUrl, String token, String changePath, int connectTimeoutMs,
                        HttpClient httpClient) {
    this.baseUrl = baseUrl;
    this.token = token;
    this.changePath = changePath == null || changePath.isBlank()
        ? AppConfig.get().hisChangePath()
        : changePath;
    this.connectTimeoutMs = Math.max(100, connectTimeoutMs);
    this.httpClient = Objects.requireNonNull(httpClient, "httpClient 不能为空");
  }

  /**
   * 提交一张调整单，成功返回回执；409 复用原回执号。
   *
   * @throws SubmitException 凭据缺失、认证/校验/限流/服务端错误、响应不可解析等
   */
  public Receipt submit(ChangeOrder order) {
    Objects.requireNonNull(order, "order 不能为空");
    ChangeOrderBuilder.requireConfirmed(order);
    requireCredentials();

    String body = requestBody(order);
    String key = idempotencyKey(order);
    HttpRequest request = HttpRequest.newBuilder()
        .uri(endpoint())
        .timeout(Duration.ofMillis(connectTimeoutMs))
        .header("Content-Type", "application/json; charset=utf-8")
        .header("Authorization", "Bearer " + token.trim())
        .header("Idempotency-Key", key)
        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
        .build();

    HttpResponse<String> response;
    try {
      response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    } catch (HttpTimeoutException e) {
      SubmitErrorMatrix.Outcome outcome = SubmitErrorMatrix.timeout();
      throw new SubmitException(outcome.code(), 0, outcome.message() + "：" + outcome.action(), e);
    } catch (ConnectException e) {
      SubmitErrorMatrix.Outcome outcome = SubmitErrorMatrix.connectionFailed();
      throw new SubmitException(outcome.code(), 0, outcome.message() + "：" + outcome.action(), e);
    } catch (IOException e) {
      SubmitErrorMatrix.Outcome outcome = SubmitErrorMatrix.connectionFailed();
      throw new SubmitException(outcome.code(), 0, outcome.message() + "：" + e.getMessage(), e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      SubmitErrorMatrix.Outcome outcome = SubmitErrorMatrix.connectionFailed();
      throw new SubmitException(outcome.code(), 0, outcome.message() + "：线程被中断", e);
    }

    int status = response.statusCode();
    String payload = response.body() == null ? "" : response.body();
    if (status >= 200 && status <= 299) {
      return parseReceipt(payload, status);
    }
    if (status == 409) {
      // 幂等重复：不另开单，直接复用 HIS 侧返回的原回执（四字段同样不得猜测）
      return parseReceipt(payload, status);
    }
    SubmitErrorMatrix.Outcome outcome = SubmitErrorMatrix.forStatus(status);
    throw new SubmitException(outcome.code(), status,
        outcome.message() + "：" + outcome.action() + "（响应摘要：" + brief(payload) + "）", null);
  }

  /** 凭据缺失时在构造请求前抛错，错误码 E-AUTH-401，不发出任何空凭据请求。 */
  public void requireCredentials() {
    StringBuilder missing = new StringBuilder();
    if (baseUrl == null || baseUrl.isBlank()) {
      missing.append("HIS_DICT_BASE_URL ");
    }
    if (token == null || token.isBlank()) {
      missing.append("HIS_DICT_TOKEN");
    }
    if (missing.length() > 0) {
      SubmitErrorMatrix.Outcome outcome = SubmitErrorMatrix.forCode("E-AUTH-401");
      throw new SubmitException(outcome.code(), 0,
          "出站配置缺失：" + missing.toString().trim() + "，请在环境变量中配置后重试（"
              + outcome.action() + "）", null);
    }
  }

  /** @return 实际请求地址，路径取自配置而非硬编码 */
  private URI endpoint() {
    String root = baseUrl.trim();
    while (root.endsWith("/")) {
      root = root.substring(0, root.length() - 1);
    }
    String path = changePath.trim();
    if (!path.startsWith("/")) {
      path = "/" + path;
    }
    return URI.create(root + path);
  }

  /** @return 出站 body（字段与顺序严格按 spec.md §2） */
  public static String requestBody(ChangeOrder order) {
    StringBuilder sb = new StringBuilder("{");
    appendString(sb, "batch_id", order.batchId(), true);
    appendString(sb, "change_ref", order.changeRef(), false);
    appendString(sb, "code", order.code(), false);
    appendString(sb, "code_keep", order.codeKeep(), false);
    appendString(sb, "action", order.action().code(), false);
    appendString(sb, "target_code", order.targetCode(), false);
    appendString(sb, "basis_rule", order.basisRule(), false);
    appendString(sb, "basis_source", order.basisSource(), false);
    appendString(sb, "source_file", order.sourceFile(), false);
    sb.append(",\"source_row\":").append(order.sourceRow());
    sb.append(",\"operator_confirmed\":").append(order.operatorConfirmed() ? "true" : "false");
    if (order.submittedAt() == null) {
      sb.append(",\"submitted_at\":null");
    } else {
      appendString(sb, "submitted_at", order.submittedAt().toString(), false);
    }
    return sb.append('}').toString();
  }

  /** @return sha256(batch_id|action|code|target_code|rule_id)，与请求头一致 */
  public static String idempotencyKey(ChangeOrder order) {
    return Idempotency.key(order.batchId(), order.action().code(), order.code(),
        order.targetCode(), order.basisRule());
  }

  private static void appendString(StringBuilder sb, String key, String value, boolean first) {
    if (!first) {
      sb.append(',');
    }
    sb.append('"').append(key).append("\":");
    if (value == null) {
      sb.append("null");
    } else {
      sb.append(quote(value));
    }
  }

  /** JSON 字符串转义（手写，避免为 12 个字段引入新依赖）。 */
  private static String quote(String value) {
    StringBuilder sb = new StringBuilder(value.length() + 2).append('"');
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"': sb.append("\\\""); break;
        case '\\': sb.append("\\\\"); break;
        case '\n': sb.append("\\n"); break;
        case '\r': sb.append("\\r"); break;
        case '\t': sb.append("\\t"); break;
        case '\b': sb.append("\\b"); break;
        case '\f': sb.append("\\f"); break;
        default:
          if (c < 0x20) {
            sb.append(String.format("\\u%04x", (int) c));
          } else {
            sb.append(c);
          }
      }
    }
    return sb.append('"').toString();
  }

  /** 解析四字段回执：缺任一字段、空值或时间不可解析均报错，不猜默认值。 */
  private static Receipt parseReceipt(String json, int status) {
    SubmitErrorMatrix.Outcome outcome = SubmitErrorMatrix.unparsable();
    String receiptNo = stringField(json, "receipt_no");
    String reviewStatus = stringField(json, "status");
    String reviewUrl = stringField(json, "review_url");
    String accepted = stringField(json, "accepted_at");
    if (isBlank(receiptNo) || isBlank(reviewStatus) || isBlank(reviewUrl) || isBlank(accepted)) {
      throw new SubmitException(outcome.code(), status,
          outcome.message() + "：需要 receipt_no / status / review_url / accepted_at 四字段齐全（"
              + outcome.action() + "）", null);
    }
    Instant acceptedAt;
    try {
      acceptedAt = Instant.parse(accepted);
    } catch (RuntimeException e) {
      throw new SubmitException(outcome.code(), status,
          outcome.message() + "：accepted_at 不是 ISO-8601 时间（" + accepted + "）", e);
    }
    return new Receipt(receiptNo, reviewStatus, reviewUrl, acceptedAt);
  }

  /** 从扁平 JSON 对象取字符串字段；不存在返回 null。 */
  private static String stringField(String json, String key) {
    if (json == null) {
      return null;
    }
    String marker = "\"" + key + "\"";
    int at = json.indexOf(marker);
    if (at < 0) {
      return null;
    }
    int colon = json.indexOf(':', at + marker.length());
    if (colon < 0) {
      return null;
    }
    int p = colon + 1;
    while (p < json.length() && Character.isWhitespace(json.charAt(p))) {
      p++;
    }
    if (p >= json.length() || json.charAt(p) != '"') {
      return null;
    }
    p++;
    StringBuilder sb = new StringBuilder();
    while (p < json.length()) {
      char c = json.charAt(p++);
      if (c == '"') {
        return sb.toString();
      }
      if (c == '\\' && p < json.length()) {
        char escaped = json.charAt(p++);
        switch (escaped) {
          case '"': sb.append('"'); break;
          case '\\': sb.append('\\'); break;
          case '/': sb.append('/'); break;
          case 'n': sb.append('\n'); break;
          case 'r': sb.append('\r'); break;
          case 't': sb.append('\t'); break;
          case 'b': sb.append('\b'); break;
          case 'f': sb.append('\f'); break;
          case 'u':
            if (p + 4 > json.length()) {
              return null;
            }
            try {
              sb.append((char) Integer.parseInt(json.substring(p, p + 4), 16));
            } catch (NumberFormatException e) {
              return null;
            }
            p += 4;
            break;
          default: return null;
        }
      } else {
        sb.append(c);
      }
    }
    return null;
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  private static String brief(String payload) {
    String trimmed = payload == null ? "" : payload.replaceAll("\\s+", " ");
    return trimmed.length() <= 120 ? trimmed : trimmed.substring(0, 120) + "…";
  }

  /** 出站失败：携带错误码与 HTTP 状态，供错误矩阵与死信队列使用。 */
  public static final class SubmitException extends RuntimeException {
    private final String errorCode;
    private final int status;

    public SubmitException(String errorCode, int status, String message, Throwable cause) {
      super(message, cause);
      this.errorCode = errorCode;
      this.status = status;
    }

    public String errorCode() { return errorCode; }
    public int status() { return status; }
    public SubmitErrorMatrix.Outcome outcome() { return SubmitErrorMatrix.forCode(errorCode); }
  }
}
