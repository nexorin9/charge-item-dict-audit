package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.io.CsvWriter;
import com.chaosforge.dictaudit.rules.Finding;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * 可核对导出：逐条结论表 CSV（UTF-8 BOM）+ XLSX（按规则分 sheet）。
 *
 * <p>导出前逐条核对 {@code source_file} / {@code source_row} 能否在给定样例文件里定位；
 * 定位不上的结论标 {@code source_lost} 并拦下，不进导出物。这样导出的每一行都能点回原文。
 */
public final class AuditExport {

  /** 逐条结论表固定列名与顺序。 */
  public static final List<String> FINDING_HEADER = List.of(
      "code", "name", "verdict", "basis_rule", "basis_clause", "basis_text",
      "source_file", "source_row");

  /** source_lost 标记。 */
  public static final String SOURCE_LOST = "source_lost";

  /** 一条被拦下的结论。 */
  public static final class Blocked {
    private final Finding finding;
    private final String reason;

    Blocked(Finding finding, String reason) {
      this.finding = finding;
      this.reason = reason;
    }

    public Finding finding() { return finding; }
    public String reason() { return reason; }

    @Override
    public String toString() { return SOURCE_LOST + "：" + finding.code() + " " + reason; }
  }

  /** 一次导出结果。 */
  public static final class ExportResult {
    private final List<Finding> written;
    private final List<Blocked> blocked;

    ExportResult(List<Finding> written, List<Blocked> blocked) {
      this.written = Collections.unmodifiableList(new ArrayList<>(written));
      this.blocked = Collections.unmodifiableList(new ArrayList<>(blocked));
    }

    public List<Finding> written() { return written; }
    public List<Blocked> blocked() { return blocked; }
    public int writtenCount() { return written.size(); }
    public int blockedCount() { return blocked.size(); }
  }

  private AuditExport() {}

  /** @param path 目标 CSV @param findings 结论 @return 导出结果（不做源定位校验） */
  public static ExportResult exportCsv(Path path, List<Finding> findings) throws IOException {
    return exportCsv(path, findings, Collections.emptyList());
  }

  /**
   * @param path 目标 CSV
   * @param findings 结论
   * @param sampleFiles 可定位的样例文件（按文件名匹配）
   * @return 导出结果；定位不上的结论进 blocked，不写进 CSV
   */
  public static ExportResult exportCsv(
      Path path, List<Finding> findings, List<Path> sampleFiles) throws IOException {
    ExportResult validated = validate(findings, sampleFiles);
    List<List<String>> rows = new ArrayList<>();
    for (Finding finding : validated.written()) {
      rows.add(toRow(finding));
    }
    CsvWriter.write(path, FINDING_HEADER, rows);
    return validated;
  }

  /**
   * 严格 CSV 导出：任何 source_lost 都抛错，不产出半份结论表。
   */
  public static ExportResult exportCsvStrict(
      Path path, List<Finding> findings, List<Path> sampleFiles) throws IOException {
    ExportResult result = exportCsv(path, findings, sampleFiles);
    if (!result.blocked().isEmpty()) {
      throw new IllegalStateException("导出被拦下：存在 " + result.blockedCount()
          + " 条 source_lost，明细：" + describeBlocked(result.blocked()));
    }
    return result;
  }

  /**
   * @param path 目标 XLSX
   * @param findings 结论
   * @param sampleFiles 可定位的样例文件
   * @return 导出结果；按规则号分 sheet，每个 sheet 保留行号与依据原文
   */
  public static ExportResult exportXlsx(
      Path path, List<Finding> findings, List<Path> sampleFiles) throws IOException {
    ExportResult validated = validate(findings, sampleFiles);
    Path parent = path.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    try (Workbook workbook = new XSSFWorkbook()) {
      Map<String, List<Finding>> grouped = new LinkedHashMap<>();
      for (Finding finding : validated.written()) {
        grouped.computeIfAbsent(finding.basis().ruleId(), key -> new ArrayList<>()).add(finding);
      }
      if (grouped.isEmpty()) {
        writeSheet(workbook.createSheet("空结论表"), Collections.emptyList());
      }
      for (Map.Entry<String, List<Finding>> entry : grouped.entrySet()) {
        writeSheet(workbook.createSheet(entry.getKey()), entry.getValue());
      }
      try (java.io.OutputStream out = Files.newOutputStream(path)) {
        workbook.write(out);
      }
    }
    return validated;
  }

  /** 逐条校验来源能否定位。 */
  public static ExportResult validate(List<Finding> findings, List<Path> sampleFiles) {
    List<Finding> written = new ArrayList<>();
    List<Blocked> blocked = new ArrayList<>();
    if (sampleFiles == null || sampleFiles.isEmpty()) {
      written.addAll(findings);
      return new ExportResult(written, blocked);
    }
    Map<String, Path> byName = new LinkedHashMap<>();
    for (Path file : sampleFiles) {
      byName.putIfAbsent(file.getFileName().toString(), file);
    }
    for (Finding finding : findings) {
      String reason = locateReason(finding, byName);
      if (reason == null) {
        written.add(finding);
      } else {
        blocked.add(new Blocked(finding, reason));
      }
    }
    return new ExportResult(written, blocked);
  }

  /** @return null 表示可定位，否则为 source_lost 原因 */
  private static String locateReason(Finding finding, Map<String, Path> byName) {
    String fileName = finding.source().sourceFile();
    Path sample = byName.get(fileName);
    if (sample == null) {
      for (Map.Entry<String, Path> entry : byName.entrySet()) {
        if (entry.getKey().endsWith(fileName) || fileName.endsWith(entry.getKey())) {
          sample = entry.getValue();
          break;
        }
      }
    }
    if (sample == null) {
      return SOURCE_LOST + "：来源文件 " + fileName + " 不在给定样例文件内";
    }
    if (!Files.exists(sample)) {
      return SOURCE_LOST + "：来源文件 " + sample + " 不存在";
    }
    int row = finding.source().sourceRow();
    try {
      if (sample.toString().toLowerCase().endsWith(".xlsx")) {
        try (Workbook workbook = org.apache.poi.ss.usermodel.WorkbookFactory.create(sample.toFile())) {
          if (workbook.getNumberOfSheets() == 0) {
            return SOURCE_LOST + "：来源文件无 sheet，" + fileName + ":" + row;
          }
          Sheet sheet = workbook.getSheetAt(0);
          Row sourceRow = sheet.getRow(row - 1);
          if (sourceRow == null) {
            return SOURCE_LOST + "：行号 " + row + " 在 " + fileName + " 中定位不到";
          }
        }
      } else {
        int lines = Files.readAllLines(sample, StandardCharsets.UTF_8).size();
        if (row > lines) {
          return SOURCE_LOST + "：行号 " + row + " 超出 " + fileName + " 的 " + lines + " 行";
        }
      }
    } catch (IOException e) {
      return SOURCE_LOST + "：来源文件 " + fileName + " 无法打开（" + e.getMessage() + "）";
    }
    return null;
  }

  private static List<String> toRow(Finding finding) {
    return List.of(
        finding.code(),
        finding.name(),
        finding.verdict().code(),
        finding.basis().ruleId(),
        finding.basis().basisClause(),
        finding.basis().basisText(),
        finding.source().sourceFile(),
        String.valueOf(finding.source().sourceRow()));
  }

  private static void writeSheet(Sheet sheet, List<Finding> findings) {
    Row header = sheet.createRow(0);
    for (int col = 0; col < FINDING_HEADER.size(); col++) {
      header.createCell(col).setCellValue(FINDING_HEADER.get(col));
    }
    for (int i = 0; i < findings.size(); i++) {
      Row row = sheet.createRow(i + 1);
      List<String> values = toRow(findings.get(i));
      for (int col = 0; col < values.size(); col++) {
        row.createCell(col).setCellValue(values.get(col));
      }
    }
  }

  private static String describeBlocked(List<Blocked> blocked) {
    Set<String> reasons = new LinkedHashSet<>();
    for (Blocked item : blocked) {
      reasons.add(item.toString());
    }
    return String.join("；", reasons);
  }
}
