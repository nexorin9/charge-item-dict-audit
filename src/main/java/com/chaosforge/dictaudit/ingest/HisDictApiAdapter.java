package com.chaosforge.dictaudit.ingest;

import com.chaosforge.dictaudit.config.AppConfig;
import com.chaosforge.dictaudit.errors.ErrorCodes;
import com.chaosforge.dictaudit.io.NameNormalizer;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 取数形态一：院内 HIS 字典服务正式接口。
 *
 * <p>协议约定：{@code GET {base}/api/v1/charge-items?page=&size=}，请求头
 * {@code Authorization: Bearer $HIS_DICT_TOKEN}。凭据与端点只从环境变量读，代码里没有密钥。
 *
 * <p>返回报文形状（字段名同时接受 snake_case 与 camelCase）：
 * <pre>
 * {"code":0,"version":"2024年版","total":12,"page":1,"size":5,
 *  "items":[{"code":"010101001","name":"一般诊察费","aliases":["普通门诊"],
 *            "parent_code":"010101000","category_code":"0101","official_code":"010101001",
 *            "content":"包括诊察...","status":"启用","price":"15.00","source_version":"2024年版"}]}
 * </pre>
 *
 * <p>失败口径：401/403 → E-AUTH-401；连接/读取超时 → E-NET-TIMEOUT（按配置重试）；
 * 报文不可读 → E-READ-001；单行缺必需字段 → E-READ-002；未知 status 不中断整批，
 * 落 UNKNOWN 并计警告。所有失败都进 {@link IngestResult#failures()}，不静默丢数据。
 */
public final class HisDictApiAdapter implements ChargeItemSource {

  private static final String SOURCE_FILE = "HIS字典服务";
  private static final int MAX_PAGES = 10000;

  private final String baseUrl;
  private final String token;
  private final String itemsPath;
  private final int pageSize;
  private final int timeoutMs;
  private final int maxRetries;
  private final HttpClient httpClient;

  /** 从环境变量构造：端点 / 路径 / 分页 / 超时来自 {@link AppConfig}，凭据来自 $HIS_DICT_TOKEN。 */
  public HisDictApiAdapter() {
    this(
        AppConfig.get().hisDictBaseUrl(),
        AppConfig.get().hisDictToken(),
        AppConfig.get().hisItemsPath(),
        AppConfig.get().pageSize(),
        AppConfig.get().connectTimeoutMs(),
        0,
        null);
  }

  /** 可注入构造重载：供测试替身使用（HttpClient / token / baseUrl 全部可替换）。 */
  public HisDictApiAdapter(String baseUrl, String token, HttpClient httpClient) {
    this(
        baseUrl,
        token,
        AppConfig.get().hisItemsPath(),
        AppConfig.get().pageSize(),
        AppConfig.get().connectTimeoutMs(),
        0,
        httpClient);
  }

  /** 完整可注入构造重载：分页大小、超时、重试次数、路径均可由测试显式给定。 */
  public HisDictApiAdapter(
      String baseUrl,
      String token,
      String itemsPath,
      int pageSize,
      int timeoutMs,
      int maxRetries,
      HttpClient httpClient) {
    if (baseUrl == null || baseUrl.trim().isEmpty()) {
      throw new IllegalStateException(
          "HIS 字典服务端点未配置：请设置环境变量 HIS_DICT_BASE_URL（取数形态一无法启动）");
    }
    this.baseUrl = stripTrailingSlash(baseUrl.trim());
    this.token = token;
    this.itemsPath = itemsPath == null || itemsPath.trim().isEmpty() ? "/api/v1/charge-items" : itemsPath.trim();
    this.pageSize = Math.max(1, pageSize);
    this.timeoutMs = Math.max(100, timeoutMs);
    this.maxRetries = Math.max(0, maxRetries);
    this.httpClient =
        httpClient != null
            ? httpClient
            : HttpClient.newBuilder().connectTimeout(Duration.ofMillis(this.timeoutMs)).build();
  }

  @Override
  public String name() {
    return "HIS字典服务正式接口";
  }

  @Override
  public List<ChargeItem> listItems() throws Exception {
    return read().items();
  }

  @Override
  public IngestResult read() throws Exception {
    List<ChargeItem> items = new ArrayList<>();
    List<IngestResult.IngestFailure> failures = new ArrayList<>();
    List<String> warnings = new ArrayList<>();

    if (token == null || token.trim().isEmpty()) {
      failures.add(
          new IngestResult.IngestFailure(
              SOURCE_FILE,
              0,
              ErrorCodes.get("E-AUTH-401").code(),
              "认证失败：环境变量 HIS_DICT_TOKEN 未设置，无法携带 Bearer 凭据请求字典服务。"
                  + ErrorCodes.get("E-AUTH-401").action()));
      return new IngestResult(items, failures, warnings, SourceKind.HIS_API);
    }

    int unknownStatusCount = 0;
    int globalRow = 0;

    for (int page = 1; page <= MAX_PAGES; page++) {
      PageResult pageResult = fetchPage(page, failures);
      if (pageResult == null) {
        // 失败已写入 failures，整批终止，不返回半截目录还假装成功
        return new IngestResult(items, failures, warnings, SourceKind.HIS_API);
      }

      List<Object> rawItems = pageResult.items;
      Integer total = pageResult.total;
      if (total != null
          && (page - 1) * pageSize + rawItems.size() != Math.min(total, page * pageSize)) {
        warnings.add(
            "第 " + page + " 页响应条数与页码不符：本页 " + rawItems.size() + " 条、size=" + pageSize
                + "、total=" + total + "，可能存在截断，请核对服务端分页");
      }

      for (int i = 0; i < rawItems.size(); i++) {
        globalRow++;
        Map<String, Object> raw = Json.object(rawItems.get(i));
        String code = firstText(raw, "code", "项目编码", "charge_item_code");
        String name = firstText(raw, "name", "项目名称", "charge_item_name");
        if (code == null || code.trim().isEmpty()) {
          failures.add(
              new IngestResult.IngestFailure(
                  SOURCE_FILE,
                  globalRow,
                  ErrorCodes.get("E-READ-002").code(),
                  "第 " + page + " 页第 " + (i + 1) + " 条缺少项目编码(code)，已进失败清单，未计入目录。"));
          continue;
        }
        if (name == null || name.trim().isEmpty()) {
          failures.add(
              new IngestResult.IngestFailure(
                  SOURCE_FILE,
                  globalRow,
                  ErrorCodes.get("E-READ-002").code(),
                  "第 " + page + " 页第 " + (i + 1) + " 条（code=" + code + "）缺少项目名称(name)，已进失败清单，未计入目录。"));
          continue;
        }

        String rawStatus = firstText(raw, "status", "状态", "有效标志");
        Status status = Status.parse(rawStatus);
        if (rawStatus != null && !rawStatus.trim().isEmpty() && status == Status.UNKNOWN) {
          unknownStatusCount++;
          warnings.add(
              "第 " + page + " 页第 " + (i + 1) + " 条（code=" + code + "）状态取值「" + rawStatus
                  + "」无法识别，已记为 unknown，不中断整批。");
        }

        String version = firstText(raw, "sourceVersion", "source_version", "version", "版本");
        if (version == null || version.trim().isEmpty()) {
          version = pageResult.version;
        }
        try {
          items.add(
              ChargeItem.builder()
                  .code(code.trim())
                  .name(NameNormalizer.normalize(name))
                  .rawName(name.trim())
                  .aliases(parseAliases(raw.get("aliases")))
                  .parentCode(firstText(raw, "parentCode", "parent_code", "上级编码"))
                  .categoryCode(firstText(raw, "categoryCode", "category_code", "类别编码"))
                  .officialCode(firstText(raw, "officialCode", "official_code", "国家编码"))
                  .content(firstText(raw, "content", "项目内涵"))
                  .status(status)
                  .price(parsePrice(raw.get("price")))
                  .source(new SourceRef(SOURCE_FILE, globalRow, version == null ? "" : version, SourceKind.HIS_API))
                  .build());
        } catch (RuntimeException e) {
          failures.add(
              new IngestResult.IngestFailure(
                  SOURCE_FILE,
                  globalRow,
                  ErrorCodes.get("E-READ-001").code(),
                  "第 " + page + " 页第 " + (i + 1) + " 条（code=" + code + "）映射为统一条目失败："
                      + e.getMessage()));
        }
      }

      // 末页判定：返回条数小于 size 即收尾；空页也收尾
      if (rawItems.size() < pageSize) {
        break;
      }
    }

    if (unknownStatusCount > 0) {
      warnings.add("未知状态枚举共 " + unknownStatusCount + " 条，已记 unknown 并继续取数。");
    }
    warnings.add("HIS 字典服务共取回 " + items.size() + " 条，失败 " + failures.size() + " 条。");
    return new IngestResult(items, failures, warnings, SourceKind.HIS_API);
  }

  /** 单页结果：条目数组 + 报文级版本号 + 可选总数。 */
  private static final class PageResult {
    private final List<Object> items;
    private final String version;
    private final Integer total;

    private PageResult(List<Object> items, String version, Integer total) {
      this.items = items;
      this.version = version;
      this.total = total;
    }
  }

  /** 取一页；失败时写入 failures 并返回 null。超时按配置重试。 */
  private PageResult fetchPage(int page, List<IngestResult.IngestFailure> failures) {
    String url =
        baseUrl + normalizePath(itemsPath) + "?page=" + page + "&size=" + pageSize;
    for (int attempt = 1; attempt <= maxRetries + 1; attempt++) {
      HttpRequest request;
      try {
        request =
            HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json; charset=UTF-8")
                .GET()
                .build();
      } catch (RuntimeException e) {
        failures.add(
            new IngestResult.IngestFailure(
                SOURCE_FILE,
                0,
                ErrorCodes.get("E-NET-TIMEOUT").code(),
                "请求地址无法构造（" + url + "）：" + e.getMessage()
                    + "。请检查 HIS_DICT_BASE_URL / HIS_ITEMS_PATH。"));
        return null;
      }

      try {
        HttpResponse<String> response =
            httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int status = response.statusCode();
        if (status == 401 || status == 403) {
          failures.add(
              new IngestResult.IngestFailure(
                  SOURCE_FILE,
                  0,
                  ErrorCodes.get("E-AUTH-401").code(),
                  "认证失败：HTTP " + status + "，请检查凭据位 HIS_DICT_TOKEN 后重试。"
                      + ErrorCodes.get("E-AUTH-401").action()));
          return null;
        }
        if (status < 200 || status >= 300) {
          failures.add(
              new IngestResult.IngestFailure(
                  SOURCE_FILE,
                  0,
                  ErrorCodes.get("E-NET-TIMEOUT").code(),
                  "HIS 字典服务返回异常状态 HTTP " + status + "（page=" + page + "），取数中止。"
                      + ErrorCodes.get("E-NET-TIMEOUT").action()));
          return null;
        }
        return parsePage(response.body(), failures);
      } catch (HttpTimeoutException e) {
        if (attempt <= maxRetries) {
          continue;
        }
        failures.add(
            new IngestResult.IngestFailure(
                SOURCE_FILE,
                0,
                ErrorCodes.get("E-NET-TIMEOUT").code(),
                "连接或读取超时（" + timeoutMs + "ms，已重试 " + maxRetries + " 次）："
                    + ErrorCodes.get("E-NET-TIMEOUT").action()));
        return null;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        failures.add(
            new IngestResult.IngestFailure(
                SOURCE_FILE,
                0,
                ErrorCodes.get("E-NET-TIMEOUT").code(),
                "取数线程被中断（page=" + page + "），已保留已取回条目。"));
        return null;
      } catch (java.io.IOException e) {
        if (attempt <= maxRetries) {
          continue;
        }
        failures.add(
            new IngestResult.IngestFailure(
                SOURCE_FILE,
                0,
                ErrorCodes.get("E-NET-TIMEOUT").code(),
                "网络连接失败或超时（page=" + page + "）：" + e.getMessage()
                    + "。" + ErrorCodes.get("E-NET-TIMEOUT").action()));
        return null;
      }
    }
    return null;
  }

  private PageResult parsePage(String body, List<IngestResult.IngestFailure> failures) {
    Object root;
    try {
      root = Json.parse(body);
    } catch (RuntimeException e) {
      failures.add(
          new IngestResult.IngestFailure(
              SOURCE_FILE,
              0,
              ErrorCodes.get("E-READ-001").code(),
              "HIS 字典服务响应报文不可读或不是合法 JSON：" + e.getMessage()
                  + "。" + ErrorCodes.get("E-READ-001").action()));
      return null;
    }
    Map<String, Object> rootMap;
    try {
      rootMap = Json.object(root);
      Object rawItems = rootMap.get("items");
      if (rawItems == null) {
        rawItems = rootMap.get("data");
      }
      List<Object> items = Json.array(rawItems);
      String version = firstText(rootMap, "sourceVersion", "source_version", "version", "版本");
      BigDecimal totalNumber = Json.number(rootMap.get("total"));
      Integer total = totalNumber == null ? null : totalNumber.intValue();
      return new PageResult(items, version == null ? "" : version, total);
    } catch (RuntimeException e) {
      failures.add(
          new IngestResult.IngestFailure(
              SOURCE_FILE,
              0,
              ErrorCodes.get("E-READ-001").code(),
              "HIS 字典服务响应报文缺少 items 数组或字段类型不符：" + e.getMessage()
                  + "。" + ErrorCodes.get("E-READ-001").action()));
      return null;
    }
  }

  private static String firstText(Map<String, Object> map, String... keys) {
    for (String key : keys) {
      Object value = map.get(key);
      if (value != null) {
        String text = Json.string(value).trim();
        if (!text.isEmpty()) {
          return text;
        }
      }
    }
    return null;
  }

  private static List<String> parseAliases(Object raw) {
    List<String> result = new ArrayList<>();
    if (raw instanceof List) {
      for (Object item : Json.array(raw)) {
        String text = Json.string(item);
        if (text != null && !text.trim().isEmpty()) {
          result.add(text.trim());
        }
      }
    } else {
      String text = Json.string(raw);
      if (text != null) {
        for (String part : text.split("[、,，;；/／|]")) {
          if (!part.trim().isEmpty()) {
            result.add(part.trim());
          }
        }
      }
    }
    return result;
  }

  private static BigDecimal parsePrice(Object raw) {
    BigDecimal value = Json.number(raw);
    return value == null ? null : value;
  }

  private static String stripTrailingSlash(String value) {
    return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
  }

  private static String normalizePath(String value) {
    String path = value.trim();
    if (path.isEmpty()) {
      return "/api/v1/charge-items";
    }
    return path.startsWith("/") ? path : "/" + path;
  }
}
