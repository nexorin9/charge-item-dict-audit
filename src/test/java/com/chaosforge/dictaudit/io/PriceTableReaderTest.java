package com.chaosforge.dictaudit.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.Status;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 价表取数的形态测试：真实导出里那些「不整齐」的地方，取数都得扛得住。
 */
class PriceTableReaderTest {

  private static final String SAMPLE_PATH = "tests/samples/price_table_sample.xlsx";

  private ReadResult readSample() throws IOException {
    return new PriceTableReader().read(new File(SAMPLE_PATH));
  }

  @Test
  @DisplayName("两行表头：探测到第 2 行是列名行，第 1 行不当数据")
  void detectsSecondRowAsHeader() throws IOException {
    ReadResult result = readSample();
    assertEquals(2, result.headerRowNumber(), "表头应落在第 2 行（物理行号）");
    assertEquals(10, result.items().size(), "应解析出 10 条目录条目");
  }

  @Test
  @DisplayName("合并单元格：上级编码向下回填，父子层级不丢")
  void backfillsMergedParentCode() throws IOException {
    ReadResult result = readSample();
    Optional<ChargeItem> child =
        result.items().stream().filter(item -> "030301002".equals(item.code())).findFirst();
    assertTrue(child.isPresent(), "应解析出静脉留置针穿刺条目");
    assertEquals(
        "030301000",
        child.get().parentCode(),
        "合并区域里的上级编码应回填到子项行，否则层级字段会丢");
  }

  @Test
  @DisplayName("生僻字：归一后原样保留，不被替换成问号")
  void keepsRareCharacters() throws IOException {
    ReadResult result = readSample();
    List<String> names = result.items().stream().map(ChargeItem::name).toList();
    assertTrue(
        names.contains("𬭸苗医体质辨识"), "生僻字条目应原样保留，实际读到：" + names);
    assertTrue(
        names.contains("龘靐动态心电监测"), "生僻字条目应原样保留，实际读到：" + names);
  }

  @Test
  @DisplayName("空行与重复表头行：跳过并计数，不进目录条目")
  void skipsBlankAndRepeatedHeaderRows() throws IOException {
    ReadResult result = readSample();
    assertTrue(
        result.warnings().contains("跳过空行 1 行"), "应计数 1 个空行，实际：" + result.warnings());
    assertTrue(
        result.warnings().contains("跳过重复表头行 1 行"),
        "应计数 1 个重复表头行，实际：" + result.warnings());
  }

  @Test
  @DisplayName("缺编码的脏行：进失败清单并给错误码，不静默丢数据")
  void reportsDirtyRowAsFailure() throws IOException {
    ReadResult result = readSample();
    assertEquals(1, result.failures().size(), "应有 1 条取数失败记录");
    ReadResult.Failure failure = result.failures().get(0);
    assertEquals("MISSING_CODE", failure.errorCode(), "失败应有明确错误码");
    assertEquals(14, failure.rowNumber(), "失败行号应指到物理第 14 行");
    assertTrue(
        failure.message().contains("项目编码"), "失败文案应点名缺哪一列，实际：" + failure.message());
  }

  @Test
  @DisplayName("状态与来源：状态不可判定时落 unknown，来源锚点四元组齐备")
  void carriesStatusAndSourceRef() throws IOException {
    ReadResult result = readSample();
    ChargeItem disabled =
        result.items().stream().filter(item -> "050501001".equals(item.code())).findFirst().orElseThrow();
    assertEquals(Status.DISABLED, disabled.status(), "停用条目应解析为 DISABLED");
    assertEquals(SourceKind.FILE_DROP, disabled.source().sourceKind(), "文件投递形态应标 FILE_DROP");
    assertEquals(SAMPLE_PATH.substring(SAMPLE_PATH.lastIndexOf('/') + 1), disabled.source().sourceFile());
    assertTrue(disabled.source().sourceRow() > 0, "每条条目都必须带原文行号");
    assertEquals("2024年版", disabled.source().sourceVersion(), "目录版本号应被读出");
  }

  @Test
  @DisplayName("缺必需列：报错文案点名缺哪一列，不猜")
  void missingRequiredColumnFails() throws IOException {
    File temp = File.createTempFile("no_header", ".xlsx");
    temp.deleteOnExit();
    try (org.apache.poi.xssf.usermodel.XSSFWorkbook workbook =
        new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
      org.apache.poi.ss.usermodel.Sheet sheet = workbook.createSheet("表");
      org.apache.poi.ss.usermodel.Row row = sheet.createRow(0);
      row.createCell(0).setCellValue("甲");
      row.createCell(1).setCellValue("乙");
      try (java.io.FileOutputStream out = new java.io.FileOutputStream(temp)) {
        workbook.write(out);
      }
    }
    IllegalArgumentException error =
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class, () -> new PriceTableReader().read(temp));
    assertTrue(
        error.getMessage().contains("项目编码") && error.getMessage().contains("项目名称"),
        "报错应点名必需列，实际：" + error.getMessage());
  }

  @Test
  @DisplayName("列名别名：院内常见写法都能认出来")
  void recognisesColumnAliases() {
    assertEquals("code", PriceTableReader.columnAliases().get("收费项目编码"));
    assertEquals("code", PriceTableReader.columnAliases().get("编码"));
    assertEquals("name", PriceTableReader.columnAliases().get("收费项目名称"));
    assertEquals("parentCode", PriceTableReader.columnAliases().get("父级编码"));
    assertEquals(
        List.of("项目编码", "项目名称"), PriceTableReader.requiredColumns(), "必需列应为编码与名称");
    assertFalse(PriceTableReader.columnAliases().isEmpty(), "别名表不应为空");
  }
}
