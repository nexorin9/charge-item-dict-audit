package com.chaosforge.dictaudit.io;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * CSV 写出：UTF-8 BOM + RFC 4180 引号转义。
 *
 * <p>写 BOM 是因为收费处的电脑十有八九装的是 Windows 版 Excel——
 * 没有 BOM 的话双击打开就是一片乱码，「能核对」就成了空话。
 */
public final class CsvWriter {

  private CsvWriter() {}

  /**
   * @param path 目标文件
   * @param header 表头列名
   * @param rows 数据行（每行是按表头顺序的单元格）
   * @throws IOException 写文件失败
   */
  public static void write(Path path, List<String> header, List<List<String>> rows) throws IOException {
    Path parent = path.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    try (Writer writer =
        new BufferedWriter(
            new OutputStreamWriter(
                Files.newOutputStream(path), StandardCharsets.UTF_8))) {
      writer.write('﻿');
      writeRow(writer, header);
      for (List<String> row : rows) {
        writeRow(writer, row);
      }
    }
  }

  private static void writeRow(Writer writer, List<String> cells) throws IOException {
    StringBuilder line = new StringBuilder();
    for (int i = 0; i < cells.size(); i++) {
      if (i > 0) {
        line.append(',');
      }
      line.append(escape(cells.get(i)));
    }
    writer.write(line.toString());
    writer.write("\n");
  }

  /** @return 转义后的单元格；含逗号、引号、换行时加引号 */
  static String escape(String value) {
    if (value == null) {
      return "";
    }
    boolean needsQuote = value.indexOf(',') >= 0
        || value.indexOf('"') >= 0
        || value.indexOf('\n') >= 0
        || value.indexOf('\r') >= 0;
    if (!needsQuote) {
      return value;
    }
    return '"' + value.replace("\"", "\"\"") + '"';
  }
}
