package com.chaosforge.dictaudit.persist;

import com.chaosforge.dictaudit.config.AppConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 结构化日志：一行一个 JSON 对象，落在 logs/ 下；字段固定，可按 batch_id 过滤查询。
 *
 * <p>每条必带 batch_id / stage / source_file / error_code / duration_ms / timestamp，
 * code 可选（无则空串）。写盘前统一走 {@link #sanitize(String)} 脱敏——本项目只处理收费目录条目，
 * 日志里不应出现患者可识别信息（手机号、身份证号、患者姓名、病历号），扫描到一律遮蔽。
 */
public final class StructuredLogger {

  private static final Pattern PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");
  private static final Pattern ID_CARD = Pattern.compile("(?<!\\d)\\d{17}[\\dXx](?!\\d)");
  private static final Pattern PATIENT_NAME =
      Pattern.compile("(患者|病人|姓名)[:：]?\\s*[\\u4e00-\\u9fa5]{2,4}");
  private static final Pattern MEDICAL_NO =
      Pattern.compile("(病历号|就诊号|住院号|门诊号)[:：]?\\s*[A-Za-z0-9]{4,}");

  private final Path logDir;
  private final Path logFile;

  public StructuredLogger(Path logDir) {
    this.logDir = logDir;
    this.logFile = logDir.resolve("structured.jsonl");
  }

  /** 使用配置里的日志目录（logs/）。 */
  public StructuredLogger() {
    this(AppConfig.get().inboxLogs());
  }

  /** @return 日志文件路径，供测试读取全文做脱敏扫描 */
  public Path logFile() {
    return logFile;
  }

  /**
   * 追加一条结构化日志。
   *
   * @return 写出的日志条目（时间戳与落盘内容一致）
   */
  public synchronized LogEntry log(
      String batchId,
      String stage,
      String sourceFile,
      String code,
      String errorCode,
      long durationMs,
      String message) {
    String occurredAt = Instant.now().toString();
    LogEntry entry =
        new LogEntry(
            occurredAt,
            nullToEmpty(batchId),
            nullToEmpty(stage),
            nullToEmpty(sourceFile),
            nullToEmpty(code),
            nullToEmpty(errorCode),
            durationMs,
            sanitize(message));
    try {
      Files.createDirectories(logDir);
      Files.writeString(
          logFile,
          toJsonLine(entry) + "\n",
          StandardCharsets.UTF_8,
          StandardOpenOption.CREATE,
          StandardOpenOption.APPEND);
    } catch (IOException e) {
      throw new IllegalStateException("结构化日志落盘失败：" + logFile, e);
    }
    return entry;
  }

  /** @return 指定批次的全部日志（按落盘顺序） */
  public List<LogEntry> query(String batchId) {
    List<LogEntry> result = new ArrayList<>();
    for (String line : readLines()) {
      LogEntry entry = parseLine(line);
      if (entry != null && entry.batchId().equals(batchId)) {
        result.add(entry);
      }
    }
    return result;
  }

  /** @return 全部日志 */
  public List<LogEntry> all() {
    List<LogEntry> result = new ArrayList<>();
    for (String line : readLines()) {
      LogEntry entry = parseLine(line);
      if (entry != null) {
        result.add(entry);
      }
    }
    return result;
  }

  private List<String> readLines() {
    try {
      if (!Files.exists(logFile)) {
        return List.of();
      }
      return Files.readAllLines(logFile, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException("结构化日志读取失败：" + logFile, e);
    }
  }

  /** 一行 JSON 对象，字段顺序固定，便于人工 grep 与机器解析。 */
  static String toJsonLine(LogEntry entry) {
    StringBuilder sb = new StringBuilder(256);
    sb.append('{');
    appendField(sb, "timestamp", entry.timestamp(), true);
    appendField(sb, "batch_id", entry.batchId(), false);
    appendField(sb, "stage", entry.stage(), false);
    appendField(sb, "source_file", entry.sourceFile(), false);
    appendField(sb, "code", entry.code(), false);
    appendField(sb, "error_code", entry.errorCode(), false);
    sb.append("\"duration_ms\":").append(entry.durationMs()).append(',');
    appendField(sb, "message", entry.message(), false);
    sb.append('}');
    return sb.toString();
  }

  private static void appendField(StringBuilder sb, String key, String value, boolean first) {
    if (!first) {
      sb.append(',');
    }
    sb.append('"').append(key).append("\":\"").append(escape(value)).append('"');
  }

  static String escape(String value) {
    StringBuilder sb = new StringBuilder(value.length() + 8);
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"':
          sb.append("\\\"");
          break;
        case '\\':
          sb.append("\\\\");
          break;
        case '\n':
          sb.append("\\n");
          break;
        case '\r':
          sb.append("\\r");
          break;
        case '\t':
          sb.append("\\t");
          break;
        default:
          if (c < 0x20) {
            sb.append(String.format("\\u%04x", (int) c));
          } else {
            sb.append(c);
          }
      }
    }
    return sb.toString();
  }

  private static LogEntry parseLine(String line) {
    if (line == null || line.isBlank()) {
      return null;
    }
    Map<String, String> fields = parseObject(line);
    if (fields.isEmpty()) {
      return null;
    }
    long duration = 0;
    try {
      duration = Long.parseLong(fields.getOrDefault("duration_ms", "0"));
    } catch (NumberFormatException ignored) {
      // 受损行按 0 处理，不影响其他行查询
    }
    return new LogEntry(
        fields.getOrDefault("timestamp", ""),
        fields.getOrDefault("batch_id", ""),
        fields.getOrDefault("stage", ""),
        fields.getOrDefault("source_file", ""),
        fields.getOrDefault("code", ""),
        fields.getOrDefault("error_code", ""),
        duration,
        fields.getOrDefault("message", ""));
  }

  /** 极简 JSON 对象解析：只解析本类写出的顶层 string / number 字段。 */
  private static Map<String, String> parseObject(String line) {
    Map<String, String> fields = new LinkedHashMap<>();
    int i = skipWhitespace(line, 0);
    if (i >= line.length() || line.charAt(i) != '{') {
      return fields;
    }
    i++;
    while (i < line.length()) {
      i = skipWhitespace(line, i);
      if (i >= line.length() || line.charAt(i) == '}') {
        break;
      }
      if (line.charAt(i) != '"') {
        i++;
        continue;
      }
      StringRef cursor = new StringRef();
      String key = parseString(line, i, cursor);
      i = skipWhitespace(line, cursor.value);
      if (i >= line.length() || line.charAt(i) != ':') {
        break;
      }
      i = skipWhitespace(line, i + 1);
      if (i < line.length() && line.charAt(i) == '"') {
        String value = parseString(line, i, cursor);
        fields.put(key, value);
        i = cursor.value;
      } else {
        int start = i;
        while (i < line.length() && line.charAt(i) != ',' && line.charAt(i) != '}') {
          i++;
        }
        fields.put(key, line.substring(start, i).trim());
      }
      i = skipWhitespace(line, i);
      if (i < line.length() && line.charAt(i) == ',') {
        i++;
      }
    }
    return fields;
  }

  private static int skipWhitespace(String text, int from) {
    int i = from;
    while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
      i++;
    }
    return i;
  }

  private static String parseString(String text, int from, StringRef cursor) {
    StringBuilder sb = new StringBuilder();
    int i = from + 1;
    while (i < text.length()) {
      char c = text.charAt(i++);
      if (c == '"') {
        cursor.value = i;
        return sb.toString();
      }
      if (c == '\\' && i < text.length()) {
        char escaped = text.charAt(i++);
        switch (escaped) {
          case 'n':
            sb.append('\n');
            break;
          case 'r':
            sb.append('\r');
            break;
          case 't':
            sb.append('\t');
            break;
          case 'u':
            if (i + 4 <= text.length()) {
              try {
                sb.append((char) Integer.parseInt(text.substring(i, i + 4), 16));
                i += 4;
              } catch (NumberFormatException ignored) {
                sb.append(escaped);
              }
            }
            break;
          default:
            sb.append(escaped);
        }
      } else {
        sb.append(c);
      }
    }
    cursor.value = i;
    return sb.toString();
  }

  private static final class StringRef {
    int value;
  }

  /** 把患者可识别信息替换为固定占位符。 */
  public static String sanitize(String text) {
    if (text == null) {
      return "";
    }
    String result = PHONE.matcher(text).replaceAll("[已脱敏]");
    result = ID_CARD.matcher(result).replaceAll("[已脱敏]");
    result = PATIENT_NAME.matcher(result).replaceAll("[已脱敏]");
    result = MEDICAL_NO.matcher(result).replaceAll("[已脱敏]");
    return result;
  }

  /** @return 文本是否含患者可识别字段（用于日志落盘后的扫描自检） */
  public static boolean containsPii(String text) {
    return text != null
        && (PHONE.matcher(text).find()
            || ID_CARD.matcher(text).find()
            || PATIENT_NAME.matcher(text).find()
            || MEDICAL_NO.matcher(text).find());
  }

  /** 一条结构化日志。 */
  public record LogEntry(
      String timestamp,
      String batchId,
      String stage,
      String sourceFile,
      String code,
      String errorCode,
      long durationMs,
      String message) {}

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }
}
