package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.config.AppConfig;
import com.chaosforge.dictaudit.errors.ErrorCodes;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * OpenAI-compatible 模型网关：全项目唯一的厂商协议出口（任务 31/32）。
 *
 * <p>业务层只经 {@link ModelGateway}，不 import 任何厂商 SDK；换 base_url 即换供应商。
 * 请求走 {@code POST {base_url}/v1/chat/completions}，带 messages 与 JSON Schema 响应约束，
 * 响应在本地过四值枚举 + 依据行号 + 依据条款校验；不合格重试 1 次，仍不合格判 unknown。
 *
 * <p>传输失败走指数退避（≤2 次）；连续失败达到阈值（默认 20）后熔断本批次，后续候选直接 unknown。
 */
public final class OpenAiCompatibleModelGateway implements ModelGateway {

  private final HttpClient client;
  private final String baseUrl;
  private final String model;
  private final String apiKey;
  private final int timeoutSeconds;
  private final int maxRetries;
  private final double temperature;
  private final int maxTokens;
  private final int circuitThreshold;
  private final ModelCallAudit audit;

  private int consecutiveFailures;
  private boolean circuitOpen;
  private int circuitSkipped;

  /** @return 从环境变量构造真实网关；缺配置时抛中文错误并点名变量 */
  public OpenAiCompatibleModelGateway() {
    this(AppConfig.get());
  }

  OpenAiCompatibleModelGateway(AppConfig config) {
    config.requireModelConfig();
    this.client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofMillis(config.connectTimeoutMs()))
        .build();
    this.baseUrl = config.modelBaseUrl();
    this.model = config.modelName();
    this.apiKey = config.modelApiKey();
    this.timeoutSeconds = config.modelTimeoutSeconds();
    this.maxRetries = config.modelMaxRetries();
    this.temperature = config.modelTemperature();
    this.maxTokens = config.modelMaxTokens();
    this.circuitThreshold = config.modelCircuitThreshold();
    this.audit = new ModelCallAudit();
  }

  /** 测试替身构造器：注入 HttpClient + baseUrl + model，其余取默认配置 */
  public OpenAiCompatibleModelGateway(HttpClient client, String baseUrl, String model) {
    this(client, baseUrl, model, null, 30, 1, 0.0, 512, 20, new ModelCallAudit());
  }

  /** 完整构造器：所有协议参数可注入，便于覆盖超时 / 重试 / 熔断等场景 */
  public OpenAiCompatibleModelGateway(HttpClient client, String baseUrl, String model,
                                      String apiKey, int timeoutSeconds, int maxRetries,
                                      double temperature, int maxTokens, int circuitThreshold,
                                      ModelCallAudit audit) {
    if (client == null || baseUrl == null || baseUrl.trim().isEmpty()
        || model == null || model.trim().isEmpty()) {
      throw new IllegalArgumentException("模型网关构造失败：HttpClient / baseUrl / model 均不可为空");
    }
    this.client = client;
    this.baseUrl = trimTrailingSlash(baseUrl);
    this.model = model;
    this.apiKey = apiKey;
    this.timeoutSeconds = Math.max(1, timeoutSeconds);
    this.maxRetries = Math.max(0, Math.min(2, maxRetries));
    this.temperature = temperature;
    this.maxTokens = Math.max(1, maxTokens);
    this.circuitThreshold = Math.max(1, circuitThreshold);
    this.audit = audit == null ? new ModelCallAudit() : audit;
  }

  private static String trimTrailingSlash(String url) {
    String value = url.trim();
    while (value.endsWith("/")) {
      value = value.substring(0, value.length() - 1);
    }
    return value;
  }

  @Override
  public String name() {
    return "OpenAI-compatible";
  }

  /** @return 本网关持有的调用审计表 */
  public ModelCallAudit audit() {
    return audit;
  }

  public boolean circuitOpen() {
    return circuitOpen;
  }

  public int consecutiveFailures() {
    return consecutiveFailures;
  }

  /** @return 熔断后直接跳过的候选数 */
  public int circuitSkipped() {
    return circuitSkipped;
  }

  /** 手动复位熔断状态，供下一批次复用同一实例 */
  public void resetCircuit() {
    this.circuitOpen = false;
    this.consecutiveFailures = 0;
    this.circuitSkipped = 0;
  }

  @Override
  public Judgement judge(CandidatePair pair, String schemaVersion) {
    String codePair = pair.key();
    if (circuitOpen) {
      circuitSkipped++;
      String reason = "模型熔断：连续 " + consecutiveFailures + " 对失败，本批次停止调用模型";
      audit.record(UUID.randomUUID().toString(), model, baseUrl, "", "", 0, 0, true,
          codePair, ErrorCodes.message("E-MODEL-UNREACH"), 0);
      return refusal(pair, schemaVersion, reason, 0, 0);
    }

    String requestBody = buildRequest(pair, schemaVersion);
    int transportAttempts = maxRetries + 1;
    int schemaAttempts = 2; // schema / 解析失败固定重试 1 次
    String responseBody = "";
    String errorCode = "";
    String errorMessage = "";
    int retries = 0;
    int httpStatus = 0;
    long start = System.nanoTime();

    for (int attempt = 0; attempt < Math.max(transportAttempts, schemaAttempts); attempt++) {
      boolean schemaFailure = false;
      try {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/v1/chat/completions"))
            .timeout(Duration.ofSeconds(timeoutSeconds))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json");
        if (apiKey != null && !apiKey.trim().isEmpty()) {
          builder.header("Authorization", "Bearer " + apiKey);
        }
        HttpRequest request = builder.POST(HttpRequest.BodyPublishers.ofString(requestBody)).build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        httpStatus = response.statusCode();
        responseBody = response.body() == null ? "" : response.body();
        if (httpStatus < 200 || httpStatus >= 300) {
          errorCode = httpErrorCode(httpStatus);
          errorMessage = "模型返回 HTTP " + httpStatus + "：" + ErrorCodes.message(errorCode);
          schemaFailure = false;
        } else {
          Parsed parsed = parseAndValidate(responseBody);
          long durationMs = elapsedMillis(start);
          consecutiveFailures = 0;
          audit.record(parsed.requestId, model, baseUrl, requestBody, responseBody,
              durationMs, retries, parsed.verdict == Verdict.UNKNOWN, codePair, "", httpStatus);
          return Judgement.builder()
              .code(pair.left().code())
              .targetCode(pair.right().code())
              .verdict(parsed.verdict)
              .reason(parsed.reason)
              .basisClause(parsed.basisClause)
              .basisSources(parsed.sources)
              .refusalReason(parsed.refusalReason)
              .requestId(parsed.requestId)
              .retries(retries)
              .durationMs(durationMs)
              .rejected(parsed.verdict == Verdict.UNKNOWN)
              .ruleVersion(schemaVersion)
              .build();
        }
      } catch (HttpTimeoutException | SocketTimeoutException e) {
        errorCode = "E-NET-TIMEOUT";
        errorMessage = "模型调用超时（" + timeoutSeconds + " 秒）：" + ErrorCodes.message(errorCode);
      } catch (ConnectException | UnknownHostException e) {
        errorCode = "E-MODEL-UNREACH";
        errorMessage = "模型端点不可达：" + ErrorCodes.message(errorCode);
      } catch (IOException e) {
        errorCode = "E-MODEL-UNREACH";
        errorMessage = "模型连接失败：" + ErrorCodes.message(errorCode);
      } catch (SchemaException e) {
        schemaFailure = true;
        errorCode = "E-MODEL-SCHEMA";
        errorMessage = "模型响应 schema 不合格：" + e.getMessage();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        errorCode = "E-MODEL-UNREACH";
        errorMessage = "模型调用被中断：" + ErrorCodes.message(errorCode);
      }

      int limit = schemaFailure ? Math.min(schemaAttempts, transportAttempts)
          : transportAttempts;
      if (attempt + 1 >= limit) {
        break;
      }
      retries++;
      backoff(attempt);
      if (schemaFailure) {
        // schema 失败只重试一次：下一轮若仍失败直接跳出
        transportAttempts = Math.min(transportAttempts, attempt + 2);
      }
    }

    consecutiveFailures++;
    if (consecutiveFailures >= circuitThreshold) {
      circuitOpen = true;
    }
    long durationMs = elapsedMillis(start);
    audit.record(UUID.randomUUID().toString(), model, baseUrl, requestBody, responseBody,
        durationMs, retries, true, codePair, errorCode, httpStatus);
    return refusal(pair, schemaVersion,
        "模型判定不可用（" + errorCode + "）：" + errorMessage, retries, durationMs);
  }

  private static String httpErrorCode(int status) {
    if (status == 401 || status == 403) {
      return "E-AUTH-401";
    }
    if (status == 429) {
      return "E-SUBMIT-429";
    }
    if (status >= 500) {
      return "E-SUBMIT-500";
    }
    return "E-MODEL-CONFIG";
  }

  private static void backoff(int attempt) {
    try {
      Thread.sleep(50L * (1L << Math.min(attempt, 4)));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static long elapsedMillis(long startNano) {
    return (System.nanoTime() - startNano) / 1_000_000L;
  }

  private Judgement refusal(CandidatePair pair, String schemaVersion, String reason,
                            int retries, long durationMs) {
    return Judgement.builder()
        .code(pair.left().code())
        .targetCode(pair.right().code())
        .verdict(Verdict.UNKNOWN)
        .reason("模型不可达或响应不合格，按禁答护栏判 unknown")
        .refusalReason(reason)
        .requestId(UUID.randomUUID().toString())
        .retries(retries)
        .durationMs(durationMs)
        .rejected(true)
        .ruleVersion(schemaVersion)
        .build();
  }

  /** 构造请求体：messages + response_format(JSON Schema) + 可配 temperature/max_tokens */
  String buildRequest(CandidatePair pair, String schemaVersion) {
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    Map<String, Object> properties = new LinkedHashMap<>();
    Map<String, Object> verdictProp = new LinkedHashMap<>();
    verdictProp.put("type", "string");
    verdictProp.put("enum", List.of("duplicate", "contained", "unrelated", "unknown"));
    properties.put("verdict", verdictProp);
    properties.put("reason", Map.of("type", "string"));
    properties.put("basis_clause", Map.of("type", "string"));
    Map<String, Object> rowsProp = new LinkedHashMap<>();
    rowsProp.put("type", "array");
    Map<String, Object> rowItem = new LinkedHashMap<>();
    rowItem.put("type", "object");
    Map<String, Object> rowProps = new LinkedHashMap<>();
    rowProps.put("source_file", Map.of("type", "string"));
    rowProps.put("source_row", Map.of("type", "integer", "minimum", 1));
    rowProps.put("source_version", Map.of("type", "string"));
    rowProps.put("source_kind", Map.of("type", "string"));
    rowItem.put("properties", rowProps);
    rowItem.put("required", List.of("source_file", "source_row"));
    rowsProp.put("items", rowItem);
    properties.put("basis_rows", rowsProp);
    properties.put("refusal_reason", Map.of("type", "string"));
    schema.put("properties", properties);
    schema.put("required", List.of("verdict", "reason", "basis_clause", "basis_rows"));
    schema.put("additionalProperties", false);

    Map<String, Object> jsonSchema = new LinkedHashMap<>();
    jsonSchema.put("name", "charge_item_verdict");
    jsonSchema.put("strict", true);
    jsonSchema.put("schema", schema);
    Map<String, Object> responseFormat = new LinkedHashMap<>();
    responseFormat.put("type", "json_schema");
    responseFormat.put("json_schema", jsonSchema);

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", model);
    body.put("messages", List.of(
        Map.of("role", "system", "content",
            "你是医保收费项目语义判定器。只输出 JSON 对象，字段：verdict（四值之一）、reason、"
                + "basis_clause（依据文件与条款）、basis_rows（至少两条，含 source_file 与 source_row）、"
                + "refusal_reason（unknown 时必填）。判不了就输出 unknown，不要硬猜。"),
        Map.of("role", "user", "content", userContent(pair, schemaVersion))));
    body.put("response_format", responseFormat);
    body.put("temperature", temperature);
    body.put("max_tokens", maxTokens);
    return toJson(body);
  }

  private static String userContent(CandidatePair pair, String schemaVersion) {
    return "规则版本：" + schemaVersion + "\n左项：" + describe(pair.left())
        + "\n右项：" + describe(pair.right())
        + "\n请判断两条是否为同一件事、是否一项内涵包含另一项，并给出两条原文行号。";
  }

  private static String describe(ChargeItem item) {
    StringBuilder sb = new StringBuilder();
    sb.append("{code:").append(item.code())
        .append(", name:").append(item.name())
        .append(", aliases:").append(item.aliases())
        .append(", content:").append(item.content() == null ? "" : item.content())
        .append(", category_code:").append(item.categoryCode())
        .append(", official_code:").append(item.officialCode())
        .append(", status:").append(item.status() == null ? "" : item.status().label())
        .append(", scope:").append(ScopeSupport.scopeOf(item))
        .append('}');
    return sb.toString();
  }

  /** 极简序列化：只支持本方法构造的 Map/List/基本类型 */
  private static String toJson(Object value) {
    if (value == null) {
      return "null";
    }
    if (value instanceof String) {
      return JsonKit.quote((String) value);
    }
    if (value instanceof Number || value instanceof Boolean) {
      return String.valueOf(value);
    }
    if (value instanceof Map) {
      StringBuilder sb = new StringBuilder("{");
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
        if (sb.length() > 1) {
          sb.append(',');
        }
        sb.append(JsonKit.quote(String.valueOf(entry.getKey()))).append(':')
            .append(toJson(entry.getValue()));
      }
      return sb.append('}').toString();
    }
    if (value instanceof Iterable) {
      StringBuilder sb = new StringBuilder("[");
      for (Object item : (Iterable<?>) value) {
        if (sb.length() > 1) {
          sb.append(',');
        }
        sb.append(toJson(item));
      }
      return sb.append(']').toString();
    }
    return JsonKit.quote(String.valueOf(value));
  }

  private static final class Parsed {
    Verdict verdict;
    String reason;
    String basisClause;
    String refusalReason;
    String requestId;
    List<SourceRef> sources = new ArrayList<>();
  }

  private static final class SchemaException extends Exception {
    SchemaException(String message) {
      super(message);
    }
  }

  /** 本地 schema 校验：四值枚举 + 依据条款 + 两条依据行；unknown 必须有拒判原因 */
  static Parsed parseAndValidate(String responseBody) throws SchemaException {
    Map<String, Object> root;
    try {
      root = JsonKit.parseObject(responseBody);
    } catch (RuntimeException e) {
      throw new SchemaException("响应不是合法 JSON 对象：" + e.getMessage());
    }
    List<Object> choices = root.get("choices") instanceof List
        ? JsonKit.asArray(root.get("choices"), "choices") : List.of();
    if (choices.isEmpty()) {
      throw new SchemaException("choices 为空，无法取得模型结论");
    }
    Object content = JsonKit.asObject(choices.get(0), "choices[0]").get("message");
    String text = "";
    if (content instanceof Map) {
      Object raw = JsonKit.asObject(content, "choices[0].message").get("content");
      if (raw instanceof String) {
        text = (String) raw;
      } else if (raw instanceof List && !((List<?>) raw).isEmpty()) {
        Object part = ((List<?>) raw).get(0);
        if (part instanceof Map) {
          text = JsonKit.str(JsonKit.asObject(part, "content[0]").get("text"));
        }
      }
    }
    if (text.trim().isEmpty()) {
      throw new SchemaException("message.content 为空或不可解析");
    }
    Map<String, Object> result;
    try {
      result = JsonKit.parseObject(text);
    } catch (RuntimeException e) {
      throw new SchemaException("结论 JSON 不可解析：" + e.getMessage());
    }
    Parsed parsed = new Parsed();
    parsed.requestId = JsonKit.str(result.get("request_id"));
    if (parsed.requestId.isEmpty()) {
      parsed.requestId = UUID.randomUUID().toString();
    }
    parsed.reason = JsonKit.str(result.get("reason"));
    parsed.basisClause = JsonKit.str(result.get("basis_clause")).trim();
    parsed.refusalReason = JsonKit.str(result.get("refusal_reason")).trim();
    String rawVerdict = JsonKit.str(result.get("verdict")).trim().toLowerCase(Locale.ROOT);
    parsed.verdict = switch (rawVerdict) {
      case "duplicate" -> Verdict.DUPLICATE;
      case "contained" -> Verdict.CONTAINED;
      case "unrelated" -> Verdict.UNRELATED;
      case "unknown" -> Verdict.UNKNOWN;
      default -> throw new SchemaException("verdict 不是四值枚举之一：" + rawVerdict);
    };
    Object rows = result.get("basis_rows");
    if (rows instanceof List) {
      for (Object row : (List<?>) rows) {
        Map<String, Object> rowMap = JsonKit.asObject(row, "basis_rows[]");
        String file = JsonKit.str(rowMap.get("source_file")).trim();
        int line = JsonKit.intVal(rowMap.get("source_row"), 0);
        if (file.isEmpty() || line < 1) {
          throw new SchemaException("依据行号不完整：source_file 为空或 source_row < 1");
        }
        String version = JsonKit.str(rowMap.get("source_version"));
        SourceKind kind = SourceKind.fromCode(JsonKit.str(rowMap.get("source_kind")));
        parsed.sources.add(new SourceRef(file, line, version,
            kind == null ? SourceKind.FILE_DROP : kind));
      }
    }
    if (parsed.verdict == Verdict.UNKNOWN) {
      if (parsed.refusalReason.isEmpty()) {
        throw new SchemaException("unknown 结论缺拒判原因 refusal_reason");
      }
    } else {
      if (parsed.basisClause.isEmpty()) {
        throw new SchemaException("非 unknown 结论缺依据条款 basis_clause");
      }
      if (parsed.sources.size() < 2) {
        throw new SchemaException("非 unknown 结论的依据行不足两条（实际 "
            + parsed.sources.size() + "）");
      }
    }
    return parsed;
  }
}
