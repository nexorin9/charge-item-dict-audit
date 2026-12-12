package com.chaosforge.dictaudit.semantic;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模型调用内存审计表：request_id / 模型 / 端点 / 输入输出哈希 / 耗时 / 重试 / 拒判 / code 对（任务 38）。
 *
 * <p>只存归一后的请求体与响应体摘要，不存原文全文；审计表列名固定，
 * {@link #patientIdentifierColumns()} 用于断言不存在患者可识别字段。
 */
public final class ModelCallAudit {

  /** 审计条目：字段顺序即报告/导出的列顺序 */
  public static final class Entry {
    private final String requestId;
    private final String batchId;
    private final String model;
    private final String baseUrl;
    private final String inputHash;
    private final String outputHash;
    private final long durationMs;
    private final int retries;
    private final boolean rejected;
    private final String codePair;
    private final String errorCode;
    private final int httpStatus;

    Entry(String requestId, String batchId, String model, String baseUrl,
          String inputHash, String outputHash, long durationMs, int retries,
          boolean rejected, String codePair, String errorCode, int httpStatus) {
      this.requestId = requestId;
      this.batchId = batchId == null ? "" : batchId;
      this.model = model;
      this.baseUrl = baseUrl;
      this.inputHash = inputHash;
      this.outputHash = outputHash;
      this.durationMs = durationMs;
      this.retries = retries;
      this.rejected = rejected;
      this.codePair = codePair;
      this.errorCode = errorCode == null ? "" : errorCode;
      this.httpStatus = httpStatus;
    }

    public String requestId() { return requestId; }
    public String batchId() { return batchId; }
    public String model() { return model; }
    public String baseUrl() { return baseUrl; }
    public String inputHash() { return inputHash; }
    public String outputHash() { return outputHash; }
    public long durationMs() { return durationMs; }
    public int retries() { return retries; }
    public boolean rejected() { return rejected; }
    public String codePair() { return codePair; }
    public String errorCode() { return errorCode; }
    public int httpStatus() { return httpStatus; }

    /** @return 固定列顺序的字段名 */
    public static List<String> columns() {
      return List.of("request_id", "batch_id", "model", "base_url", "input_hash",
          "output_hash", "duration_ms", "retries", "rejected", "code_pair",
          "error_code", "http_status");
    }

    /** @return 与 {@link #columns()} 对齐的一行值 */
    public List<String> values() {
      return List.of(requestId, batchId, model, baseUrl, inputHash, outputHash,
          String.valueOf(durationMs), String.valueOf(retries), String.valueOf(rejected),
          codePair, errorCode, String.valueOf(httpStatus));
    }

    /** @return 结构化 JSON，供界面与审计落盘共用 */
    public String toJson() {
      Map<String, Object> map = new LinkedHashMap<>();
      List<String> columns = columns();
      List<String> values = values();
      for (int i = 0; i < columns.size(); i++) {
        map.put(columns.get(i), values.get(i));
      }
      StringBuilder sb = new StringBuilder("{");
      for (Map.Entry<String, Object> entry : map.entrySet()) {
        if (sb.length() > 1) {
          sb.append(',');
        }
        sb.append(JsonKit.quote(entry.getKey())).append(':');
        Object value = entry.getValue();
        if (value instanceof Number || value instanceof Boolean) {
          sb.append(value);
        } else {
          sb.append(JsonKit.quote((String) value));
        }
      }
      return sb.append('}').toString();
    }
  }

  /** 固定列名，供隐私扫描断言使用 */
  private static final List<String> COLUMNS = Entry.columns();

  /** 患者可识别列名黑名单：审计表出现任一即视为隐私缺陷 */
  private static final List<String> PATIENT_COLUMNS = List.of(
      "patient", "patient_id", "patient_name", "name", "id_card", "identity",
      "idcard", "phone", "mobile", "birth", "birthday", "address", "medical_record",
      "mrn", "diagnosis", "symptom", "gender", "age", "患者", "姓名", "身份证",
      "病历", "手机号", "住址", "诊断");

  /** 并发批次下由多线程写入，必须线程安全 */
  private final List<Entry> entries = new java.util.concurrent.CopyOnWriteArrayList<>();
  private String currentBatch = "";

  /** @return 固定列名（只读） */
  public List<String> columns() {
    return Collections.unmodifiableList(COLUMNS);
  }

  /** 设置当前批次号，后续记录的条目都带上它 */
  public void beginBatch(String batchId) {
    this.currentBatch = batchId == null ? "" : batchId;
  }

  /** @return 当前批次号 */
  public String currentBatch() {
    return currentBatch;
  }

  /** @return 记录一条调用并返回该条目 */
  public Entry record(String requestId, String model, String baseUrl, String requestBody,
                      String responseBody, long durationMs, int retries, boolean rejected,
                      String codePair, String errorCode, int httpStatus) {
    Entry entry = new Entry(requestId, currentBatch, model, baseUrl,
        sha256(requestBody == null ? "" : requestBody),
        sha256(responseBody == null ? "" : responseBody),
        durationMs, retries, rejected, codePair, errorCode, httpStatus);
    entries.add(entry);
    return entry;
  }

  /** @return 按 request_id 反查，找不到返回 null */
  public Entry byRequestId(String requestId) {
    for (Entry entry : entries) {
      if (entry.requestId().equals(requestId)) {
        return entry;
      }
    }
    return null;
  }

  /** @return 按 code（左或右）反查 */
  public List<Entry> byCode(String code) {
    List<Entry> found = new ArrayList<>();
    if (code == null) {
      return found;
    }
    for (Entry entry : entries) {
      String pair = entry.codePair();
      if (pair.equals(code) || pair.startsWith(code + "|") || pair.endsWith("|" + code)) {
        found.add(entry);
      }
    }
    return found;
  }

  /** @return 按批次号反查 */
  public List<Entry> byBatch(String batchId) {
    List<Entry> found = new ArrayList<>();
    for (Entry entry : entries) {
      if (entry.batchId().equals(batchId == null ? "" : batchId)) {
        found.add(entry);
      }
    }
    return found;
  }

  /** @return 全部条目的只读快照 */
  public List<Entry> all() {
    return Collections.unmodifiableList(new ArrayList<>(entries));
  }

  public int size() {
    return entries.size();
  }

  /** @return 审计表里出现的患者可识别列名（正常应为空） */
  public List<String> patientIdentifierColumns() {
    List<String> found = new ArrayList<>();
    for (String column : COLUMNS) {
      String normalized = column.toLowerCase();
      for (String forbidden : PATIENT_COLUMNS) {
        if (normalized.equals(forbidden.toLowerCase())) {
          found.add(column);
          break;
        }
      }
    }
    return found;
  }

  /** @return 逐条审计 JSON（每行一个对象） */
  public String toJsonLines() {
    StringBuilder sb = new StringBuilder();
    for (Entry entry : entries) {
      sb.append(entry.toJson()).append('\n');
    }
    return sb.toString();
  }

  /** @return SHA-256 小写十六进制；同一输入恒定 */
  public static String sha256(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] bytes = digest.digest((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder(bytes.length * 2);
      for (byte b : bytes) {
        sb.append(String.format("%02x", b & 0xff));
      }
      return sb.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 不可用，无法生成审计哈希", e);
    }
  }
}
