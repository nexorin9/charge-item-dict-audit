package com.chaosforge.dictaudit.persist;

import com.chaosforge.dictaudit.errors.ErrorCodes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 错误码单一真源表（任务 51 的持久化导出面）。
 *
 * <p>数据完全来自 {@code errors.ErrorCodes.all()}，本类不复制、不改写任何文案；
 * 只负责给界面、日志和写回错误矩阵提供同一种表形状（CSV / 列表），避免三处各写一份说法。
 */
public final class ErrorCodeRegistry {

  /** 错误码表的一行：码 / 中文文案 / 处置动作。 */
  public record Entry(String code, String message, String action) {}

  private ErrorCodeRegistry() {}

  /** @return 全部错误码定义（按 ErrorCodes 的注册顺序） */
  public static List<Entry> all() {
    List<Entry> result = new ArrayList<>();
    for (Map.Entry<String, ErrorCodes.Definition> item : ErrorCodes.all().entrySet()) {
      ErrorCodes.Definition definition = item.getValue();
      result.add(new Entry(definition.code(), definition.message(), definition.action()));
    }
    return result;
  }

  /** @return 指定错误码定义，未登记返回 null（不静默兜底） */
  public static Entry get(String code) {
    ErrorCodes.Definition definition = ErrorCodes.get(code);
    return definition == null
        ? null
        : new Entry(definition.code(), definition.message(), definition.action());
  }

  public static boolean contains(String code) {
    return ErrorCodes.get(code) != null;
  }

  /** @return CSV 文本（UTF-8 BOM 由调用方决定），表头 code,message,action */
  public static String toCsv() {
    StringBuilder sb = new StringBuilder("code,message,action\n");
    for (Entry entry : all()) {
      sb.append(csvField(entry.code()))
          .append(',')
          .append(csvField(entry.message()))
          .append(',')
          .append(csvField(entry.action()))
          .append('\n');
    }
    return sb.toString();
  }

  /** 导出错误码表到 reports/ 目录，返回落盘路径。 */
  public static Path exportCsv(Path reportsDir) {
    try {
      Files.createDirectories(reportsDir);
      Path out = reportsDir.resolve("error-codes.csv");
      Files.writeString(out, toCsv(), StandardCharsets.UTF_8);
      return out;
    } catch (IOException e) {
      throw new IllegalStateException("错误码表导出失败：" + reportsDir, e);
    }
  }

  private static String csvField(String value) {
    if (value == null) {
      return "";
    }
    String escaped = value.replace("\"", "\"\"");
    return escaped.contains(",") || escaped.contains("\n") || escaped.contains("\"")
        ? '"' + escaped + '"'
        : escaped;
  }
}
