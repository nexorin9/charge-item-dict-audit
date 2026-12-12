package com.chaosforge.dictaudit.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 文件投递 adapter 的真实形态与失败路径测试。 */
class FileDropAdapterTest {

  private static final Path SAMPLES = Path.of("tests/samples");

  @TempDir Path tempDir;

  private IngestResult readSample(String fileName) throws Exception {
    Files.copy(SAMPLES.resolve(fileName), tempDir.resolve(fileName), StandardCopyOption.REPLACE_EXISTING);
    return new FileDropAdapter(tempDir).read();
  }

  @Test
  @DisplayName("GB18030 生僻字：UTF-8 失败后重试 GB18030 一次，字符不丢")
  void gb18030RareCharacters() throws Exception {
    IngestResult result = readSample("gb18030_rare_chars.csv");
    assertTrue(result.failures().isEmpty(), "GB18030 重试应成功：" + result.failures());
    assertEquals(3, result.items().size());
    List<String> names = result.items().stream().map(ChargeItem::name).toList();
    assertTrue(names.contains("𬭸苗医体质辨识"), "生僻字应原样保留，实际：" + names);
    assertTrue(names.contains("龘靐动态心电监测"), "生僻字应原样保留，实际：" + names);
    assertTrue(names.contains("𰻞面食加工费"), "生僻字应原样保留，实际：" + names);
  }

  @Test
  @DisplayName("多表头 + 合并单元格：父级回填，空行/重复表头/脏行计数正确")
  void multiHeaderAndMergedCells() throws Exception {
    IngestResult result = readSample("multi_header_merged.xlsx");
    assertEquals(4, result.items().size());
    ChargeItem child =
        result.items().stream()
            .filter(item -> "010101002".equals(item.code()))
            .findFirst()
            .orElseThrow();
    assertEquals("010101000", child.parentCode(), "合并单元格的上级编码应向下回填");
    assertTrue(result.warnings().stream().anyMatch(w -> w.contains("跳过空行 1 行")));
    assertTrue(result.warnings().stream().anyMatch(w -> w.contains("跳过重复表头行 1 行")));
    assertEquals(1, result.failures().size());
    assertEquals("E-READ-002", result.failures().get(0).errorCode());
  }

  @Test
  @DisplayName("缺必需列：E-READ-002 且列出已见列名，整批不进入判定")
  void missingRequiredColumn() throws Exception {
    IngestResult result = readSample("missing_column.csv");
    assertEquals(1, result.failures().size());
    assertEquals("E-READ-002", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("已见列名"));
    assertTrue(result.failures().get(0).reason().contains("甲列"));
    assertTrue(result.items().isEmpty());
  }

  @Test
  @DisplayName("脏行：缺编码与缺名称各进失败清单，带物理行号")
  void dirtyRowsCounted() throws Exception {
    IngestResult result = readSample("dirty_rows.csv");
    assertEquals(1, result.items().size());
    assertEquals(2, result.failures().size());
    assertTrue(result.failures().stream().allMatch(f -> "E-READ-002".equals(f.errorCode())));
    assertTrue(result.failures().stream().anyMatch(f -> f.sourceRow() == 3));
    assertTrue(result.failures().stream().anyMatch(f -> f.sourceRow() == 4));
  }

  @Test
  @DisplayName("编码双重失败：UTF-8 与 GB18030 都解不开时整文件标 unreadable")
  void unreadableEncoding() throws Exception {
    Path file = tempDir.resolve("unreadable.csv");
    Files.write(file, new byte[] {(byte) 0xFF, (byte) 0xFE, (byte) 0xFF, 0x0A});
    IngestResult result = new FileDropAdapter(tempDir).read();
    assertEquals("E-READ-001", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("unreadable"));
    assertTrue(result.items().isEmpty());
  }

  @Test
  @DisplayName("投递目录不存在：E-READ-001 且给中文提示")
  void missingDirectory() throws Exception {
    IngestResult result = new FileDropAdapter(tempDir.resolve("不存在")).read();
    assertEquals("E-READ-001", result.failures().get(0).errorCode());
    assertTrue(result.failures().get(0).reason().contains("文件投递目录不存在"));
  }

  @Test
  @DisplayName("超长内涵：完整保留，不截断")
  void longContentPreserved() throws Exception {
    IngestResult result = readSample("long_content.csv");
    assertEquals(1, result.items().size());
    assertTrue(result.items().get(0).content().length() >= 2400);
  }

  @Test
  @DisplayName("空目录：给警告而不是静默返回空结果")
  void emptyDirectoryWarns() throws Exception {
    IngestResult result = new FileDropAdapter(tempDir).read();
    assertTrue(result.warnings().stream().anyMatch(w -> w.contains("没有 .xlsx / .csv 文件")));
    assertFalse(result.items().isEmpty() && result.warnings().isEmpty());
  }

  @Test
  @DisplayName("共享样例 xlsx / csv 两路都能解析出 12 条且无失败")
  void sharedSamplesParseCleanly() throws Exception {
    assertEquals(12, readSample("shared_catalog_filedrop.xlsx").items().size());
    Path other = Files.createTempDirectory("filedrop-other");
    Files.copy(
        SAMPLES.resolve("shared_catalog_filedrop.csv"),
        other.resolve("shared_catalog_filedrop.csv"),
        StandardCopyOption.REPLACE_EXISTING);
    IngestResult csv = new FileDropAdapter(other).read();
    assertEquals(12, csv.items().size());
    assertTrue(csv.failures().isEmpty(), "csv 共享样例不应有失败：" + csv.failures());
  }
}
