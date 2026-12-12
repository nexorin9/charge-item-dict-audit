package com.chaosforge.dictaudit.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 官方公开目录 adapter 的六列口径、9 位码、映射与版本冲突测试。 */
class OfficialCatalogAdapterTest {

  private static final Path SAMPLES = Path.of("tests/samples");
  private static final Path SNAPSHOT = Path.of("data/official_catalog/official_catalog.xlsx");

  @TempDir Path tempDir;

  @Test
  @DisplayName("共享样例：六列 + 映射列齐备，12 条逐条可读")
  void sharedOfficialSample() throws Exception {
    IngestResult result = new OfficialCatalogAdapter(SAMPLES.resolve("shared_catalog_official.xlsx")).read();
    assertTrue(result.failures().isEmpty(), "映射列齐备时不应有失败：" + result.failures());
    assertEquals(12, result.items().size());
    assertEquals("2024年版", result.items().get(0).source().sourceVersion());
    assertTrue(result.items().get(0).officialCode().matches("\\d{9}"));
  }

  @Test
  @DisplayName("映射列缺失：E-CATALOG-MAP + scope_conflict，行不丢")
  void mappingColumnMissing() throws Exception {
    IngestResult result =
        new OfficialCatalogAdapter(SAMPLES.resolve("official_catalog_no_mapping.xlsx")).read();
    assertTrue(
        result.failures().stream().anyMatch(f -> "E-CATALOG-MAP".equals(f.errorCode())));
    assertTrue(result.warnings().stream().anyMatch(w -> w.contains("scope_conflict")));
    assertEquals(3, result.items().size(), "标 scope_conflict 不等于丢行");
  }

  @Test
  @DisplayName("版本口径冲突：E-CATALOG-SCOPE，冲突行进失败清单")
  void versionConflict() throws Exception {
    IngestResult result =
        new OfficialCatalogAdapter(SAMPLES.resolve("official_catalog_version_conflict.xlsx"))
            .read();
    assertEquals(3, result.failures().stream().filter(f -> "E-CATALOG-SCOPE".equals(f.errorCode())).count());
    assertTrue(result.items().isEmpty(), "版本冲突行不进入本批口径对照");
    assertTrue(result.warnings().stream().anyMatch(w -> w.contains("版本冲突")));
  }

  @Test
  @DisplayName("真实规模回灌：8000 行快照丢行数 = 0")
  void realScaleSnapshot() throws Exception {
    // 发布前清理会删 data/ 运行时缓存；仓内 tests/samples 快照是保留的权威副本。
    Path scaleFile = Files.isRegularFile(SNAPSHOT)
        ? SNAPSHOT
        : SAMPLES.resolve("official_catalog_snapshot.xlsx");
    assertTrue(Files.isRegularFile(scaleFile),
        "快照缺失：请先运行 scripts/fetch_official_catalog.py 或保留 tests/samples 快照");
    IngestResult result = new OfficialCatalogAdapter(scaleFile).read();
    assertEquals(8000, result.items().size(), "快照 8000 条应全部进入条目");
    assertEquals(
        0,
        result.failures().stream().filter(f -> f.sourceRow() > 0).count(),
        "丢行必须为 0；失败只能在文件级（如缺映射列）");
    assertTrue(
        OfficialCatalogAdapter.coversSixColumns(OfficialCatalogAdapter.SIX_COLUMNS));
  }

  @Test
  @DisplayName("文件不存在：E-READ-001 且提示先跑抓取脚本")
  void missingFile() throws Exception {
    IngestResult result = new OfficialCatalogAdapter(SAMPLES.resolve("不存在的目录.xlsx")).read();
    assertEquals("E-READ-001", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("fetch_official_catalog.py"));
  }

  @Test
  @DisplayName("非 9 位国家编码：忽略官方码并记警告，不静默保留")
  void nonNineDigitOfficialCode() throws Exception {
    Path file = tempDir.resolve("bad_code.xlsx");
    try (XSSFWorkbook workbook = new XSSFWorkbook()) {
      Sheet sheet = workbook.createSheet("目录");
      Row header = sheet.createRow(0);
      String[] headers = {
        "项目编码", "名称", "项目内涵", "除外内容", "计价单位", "价格", "国家编码", "版本"
      };
      for (int i = 0; i < headers.length; i++) {
        header.createCell(i).setCellValue(headers[i]);
      }
      Row row = sheet.createRow(1);
      String[] values = {"080801001", "测试项目", "内涵", "无", "次", "8.00", "123", "2024年版"};
      for (int i = 0; i < values.length; i++) {
        row.createCell(i).setCellValue(values[i]);
      }
      try (var out = Files.newOutputStream(file)) {
        workbook.write(out);
      }
    }
    IngestResult result = new OfficialCatalogAdapter(file).read();
    assertEquals(1, result.items().size());
    assertNull(result.items().get(0).officialCode(), "非法 9 位码应被忽略");
    assertTrue(result.warnings().stream().anyMatch(w -> w.contains("不是 9 位数字")));
  }

  @Test
  @DisplayName("六列字段清单：验收常量齐备")
  void sixColumnsConstant() {
    assertEquals(6, OfficialCatalogAdapter.SIX_COLUMNS.size());
    assertTrue(OfficialCatalogAdapter.SIX_COLUMNS.contains("项目内涵"));
    assertTrue(OfficialCatalogAdapter.SIX_COLUMNS.contains("除外内容"));
    assertFalse(OfficialCatalogAdapter.SIX_COLUMNS.isEmpty());
  }
}
