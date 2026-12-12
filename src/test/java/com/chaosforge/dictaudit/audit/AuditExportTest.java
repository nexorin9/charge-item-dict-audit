package com.chaosforge.dictaudit.audit;

import static com.chaosforge.dictaudit.audit.AuditTestSupport.SAMPLE;
import static com.chaosforge.dictaudit.audit.AuditTestSupport.item;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.R1SameCodeRule;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 可核对导出：CSV / XLSX 条目数一致，source_lost 被拦下。 */
class AuditExportTest {

  @TempDir Path tempDir;

  private List<Finding> sampleFindings() {
    List<ChargeItem> items = List.of(
        item("010101001", null, 3),
        item("010101001", null, 4));
    return new ArrayList<>(R1SameCodeRule.evaluate(items));
  }

  @Test
  @DisplayName("CSV 导出：UTF-8 BOM + 固定表头，条目数与结论数相等")
  void csvExportMatchesFindings() throws Exception {
    List<Finding> findings = sampleFindings();
    Path out = tempDir.resolve("findings.csv");

    AuditExport.ExportResult result = AuditExport.exportCsv(out, findings, List.of(SAMPLE));

    assertEquals(2, result.writtenCount());
    assertEquals(0, result.blockedCount());
    assertTrue(Files.exists(out));
    byte[] bytes = Files.readAllBytes(out);
    assertEquals((byte) 0xEF, bytes[0]);
    assertEquals((byte) 0xBB, bytes[1]);
    assertEquals((byte) 0xBF, bytes[2]);
    List<String> lines = stripBom(Files.readAllLines(out, StandardCharsets.UTF_8));
    assertEquals(String.join(",", AuditExport.FINDING_HEADER), lines.get(0));
    assertEquals(3, lines.size(), "表头 + 2 条结论");
  }

  @Test
  @DisplayName("XLSX 导出：按规则分 sheet，条目数与 CSV 一致")
  void xlsxExportMatchesCsv() throws Exception {
    List<Finding> findings = sampleFindings();
    Path xlsx = tempDir.resolve("findings.xlsx");
    Path csv = tempDir.resolve("findings.csv");

    AuditExport.ExportResult xlsxResult = AuditExport.exportXlsx(xlsx, findings, List.of(SAMPLE));
    AuditExport.ExportResult csvResult = AuditExport.exportCsv(csv, findings, List.of(SAMPLE));
    assertEquals(csvResult.writtenCount(), xlsxResult.writtenCount());

    try (InputStream in = Files.newInputStream(xlsx); Workbook workbook = WorkbookFactory.create(in)) {
      Sheet sheet = workbook.getSheet("R1");
      assertTrue(sheet != null, "应有 R1 sheet");
      assertEquals(3, sheet.getPhysicalNumberOfRows(), "表头 + 2 条结论");
      Row first = sheet.getRow(1);
      assertEquals("R1", first.getCell(3).getStringCellValue());
      assertEquals("3", first.getCell(7).getStringCellValue());
    }
  }

  @Test
  @DisplayName("source_lost：行号定位不上，标 source_lost 并拦下")
  void sourceLostIsBlocked() throws Exception {
    List<Finding> findings = new ArrayList<>(sampleFindings());
    findings.add(new Finding("LOST", "定位不上", com.chaosforge.dictaudit.model.Verdict.UNKNOWN,
        R1SameCodeRule.BASIS, item("LOST", null, 99999).source()));
    Path out = tempDir.resolve("blocked.csv");

    AuditExport.ExportResult result = AuditExport.exportCsv(out, findings, List.of(SAMPLE));

    assertEquals(2, result.writtenCount());
    assertEquals(1, result.blockedCount());
    assertTrue(result.blocked().get(0).reason().contains(AuditExport.SOURCE_LOST));
    List<String> lines = Files.readAllLines(out, StandardCharsets.UTF_8);
    assertEquals(3, lines.size(), "被拦下的结论不写进 CSV");
  }

  @Test
  @DisplayName("source_lost：来源文件不在给定样例内也拦下")
  void sourceFileLostIsBlocked() {
    List<Finding> findings = List.of(new Finding("X", "跨文件", com.chaosforge.dictaudit.model.Verdict.UNKNOWN,
        R1SameCodeRule.BASIS, AuditTestSupport.sourceItem("X", null, 3, "not-provided.xlsx").source()));

    AuditExport.ExportResult result = AuditExport.validate(findings, List.of(SAMPLE));

    assertEquals(0, result.writtenCount());
    assertEquals(1, result.blockedCount());
    assertTrue(result.blocked().get(0).reason().contains("不在给定样例文件内"));
  }

  @Test
  @DisplayName("严格导出：source_lost 时抛中文错误，不产出半份结论表")
  void strictExportThrows() {
    List<Finding> findings = List.of(new Finding("X", "越界", com.chaosforge.dictaudit.model.Verdict.UNKNOWN,
        R1SameCodeRule.BASIS, item("X", null, 99999).source()));

    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> AuditExport.exportCsvStrict(tempDir.resolve("strict.csv"), findings, List.of(SAMPLE)));
    assertTrue(error.getMessage().contains("source_lost"));
  }

  private static List<String> stripBom(List<String> lines) {
    List<String> result = new ArrayList<>();
    for (String line : lines) {
      result.add(line.startsWith("﻿") ? line.substring(1) : line);
    }
    return result;
  }
}
