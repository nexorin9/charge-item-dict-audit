package com.chaosforge.dictaudit.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 价表样例夹具的自检：样例必须在，且形态确实是「真实导出」而不是干净表格。
 *
 * <p>样例缺失时重建一次；重建后立刻校验形态，避免夹具被人手改成「整齐表格」而测试还绿。
 */
class SampleFixtureTest {

  private static final String SAMPLE_PATH = "tests/samples/price_table_sample.xlsx";

  private static Workbook workbook;

  @BeforeAll
  static void ensureSample() throws Exception {
    File sample = new File(SAMPLE_PATH);
    if (!sample.exists()) {
      try (OutputStream out = new FileOutputStream(sample);
          Workbook created = new XSSFWorkbook()) {
        SampleFixtureBuilder.writeSample(created);
        created.write(out);
      }
    }
    workbook = new XSSFWorkbook(sample);
  }

  @Test
  @DisplayName("样例存在且非空")
  void sampleExists() {
    File sample = new File(SAMPLE_PATH);
    assertTrue(sample.exists(), "样例价表应存在：" + SAMPLE_PATH);
    assertTrue(sample.length() > 0, "样例价表不应为空文件");
  }

  @Test
  @DisplayName("两行表头：第 1 行是分组标题，第 2 行才是列名")
  void twoRowHeader() {
    Sheet sheet = workbook.getSheetAt(0);
    Row groupRow = sheet.getRow(0);
    assertNotNull(groupRow, "第 1 行应是分组表头");
    assertEquals(
        "医疗收费项目目录（2024年版）", groupRow.getCell(0).getStringCellValue(), "第 1 行应是分组标题");

    Row headerRow = sheet.getRow(1);
    assertNotNull(headerRow, "第 2 行应是列名行");
    for (int col = 0; col < SampleFixtureBuilder.HEADERS.length; col++) {
      assertEquals(
          SampleFixtureBuilder.HEADERS[col],
          headerRow.getCell(col).getStringCellValue(),
          "第 " + (col + 1) + " 列列名应与词表一致");
    }
  }

  @Test
  @DisplayName("含横向合并的分组表头与纵向合并的上级编码列")
  void mergedRegionsExist() {
    Sheet sheet = workbook.getSheetAt(0);
    boolean hasHorizontalGroup = false;
    boolean hasVerticalParent = false;
    for (CellRangeAddress range : sheet.getMergedRegions()) {
      if (range.getFirstRow() == range.getLastRow() && range.getFirstColumn() == 0) {
        hasHorizontalGroup = true;
      }
      if (range.getFirstRow() != range.getLastRow() && range.getFirstColumn() == 3) {
        hasVerticalParent = true;
      }
    }
    assertTrue(hasHorizontalGroup, "样例应有横向合并的分组表头");
    assertTrue(hasVerticalParent, "样例应有纵向合并的「上级编码」列");
  }

  @Test
  @DisplayName("含 GBK 装不下的生僻字，且未被替换")
  void rareCharactersSurvive() {
    Sheet sheet = workbook.getSheetAt(0);
    Set<String> names = new HashSet<>();
    for (int rowIndex = 0; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
      Row row = sheet.getRow(rowIndex);
      if (row == null) {
        continue;
      }
      Cell cell = row.getCell(1);
      if (cell != null && cell.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING) {
        names.add(cell.getStringCellValue());
      }
    }
    assertTrue(
        names.contains("𬭸苗医体质辨识"),
        "样例应含生僻字条目 𬭸苗医体质辨识，实际读到：" + names);
    assertTrue(
        names.contains("龘靐动态心电监测"),
        "样例应含生僻字条目 龘靐动态心电监测，实际读到：" + names);
  }

  @Test
  @DisplayName("含空行、重复表头行与缺编码的脏行")
  void dirtyShapesExist() {
    Sheet sheet = workbook.getSheetAt(0);
    boolean blankRow = false;
    boolean repeatedHeader = false;
    boolean missingCode = false;
    for (int rowIndex = 0; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
      Row row = sheet.getRow(rowIndex);
      if (row == null) {
        blankRow = true;
        continue;
      }
      Cell code = row.getCell(0);
      Cell name = row.getCell(1);
      if (code == null && name == null) {
        blankRow = true;
        continue;
      }
      String codeText = code == null ? "" : code.getStringCellValue().trim();
      String nameText = name == null ? "" : name.getStringCellValue().trim();
      if (codeText.equals("项目编码") && nameText.equals("项目名称")) {
        repeatedHeader = true;
      }
      if (codeText.isEmpty() && nameText.equals("缺编码的脏行")) {
        missingCode = true;
      }
    }
    assertTrue(blankRow, "样例应含空行");
    assertTrue(repeatedHeader, "样例应含重复表头行");
    assertTrue(missingCode, "样例应含缺「项目编码」的脏行");
  }

  @Test
  @DisplayName("含两组同码条目，供 R1 同码重复判定")
  void twoDuplicateCodeGroupsExist() {
    List<String> codes = new ArrayList<>();
    Sheet sheet = workbook.getSheetAt(0);
    for (int rowIndex = 2; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
      Row row = sheet.getRow(rowIndex);
      if (row == null) {
        continue;
      }
      Cell code = row.getCell(0);
      if (code == null) {
        continue;
      }
      String text = code.getStringCellValue().trim();
      if (!text.isEmpty()) {
        codes.add(text);
      }
    }
    Set<String> seen = new HashSet<>();
    int duplicateGroups = 0;
    for (String code : codes) {
      if (!seen.add(code)) {
        duplicateGroups++;
      }
    }
    assertTrue(
        duplicateGroups >= 2, "样例应至少含 2 处同码重复，实际 " + duplicateGroups + " 处");
  }
}
