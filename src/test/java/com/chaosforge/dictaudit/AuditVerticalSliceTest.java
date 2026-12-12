package com.chaosforge.dictaudit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.audit.AuditOperation;
import com.chaosforge.dictaudit.audit.AuditReport;
import com.chaosforge.dictaudit.audit.ResultsToTable;
import com.chaosforge.dictaudit.command.AuditCommand;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 端到端竖切：真实形态价表 → 同码重复判定（带原文行号与依据条款）→ 落盘产物。
 *
 * <p>这是本项目主路径的验收点：一条命令跑完，能拿到一张人可以直接拿去核对的表。
 */
class AuditVerticalSliceTest {

  private static final String SAMPLE_PATH = "tests/samples/price_table_sample.xlsx";

  @Test
  @DisplayName("竖切：一条命令产出带原文行号与依据条款的重复项清单")
  void verticalSliceProducesCheckableFindings(@TempDir Path tempDir) throws Exception {
    Path out = tempDir.resolve("audit.csv");
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    PrintStream stream = new PrintStream(captured, true, StandardCharsets.UTF_8);

    new AuditCommand(stream)
        .execute(null, new String[] {"--file", SAMPLE_PATH, "--out", out.toString()});

    assertTrue(Files.exists(out), "结论表应落盘：" + out);
    List<String> lines = Files.readAllLines(out, StandardCharsets.UTF_8);
    assertTrue(lines.size() >= 3, "结论表至少应有表头 + 2 条结论，实际 " + lines.size() + " 行");
    assertEquals(
        "code,name,verdict,basis_rule,basis_clause,source_file,source_row",
        stripBom(lines.get(0)),
        "结论表列名与顺序应固定");

    int withEvidence = 0;
    for (int i = 1; i < lines.size(); i++) {
      String[] cells = lines.get(i).split(",", -1);
      assertEquals(7, cells.length, "每行应有 7 列，实际：" + lines.get(i));
      if (cells[3].equals("R1") && !cells[4].isEmpty() && !cells[6].isEmpty()) {
        withEvidence++;
      }
    }
    assertTrue(withEvidence >= 2, "至少应有 2 条带规则号、依据条款与原文行号的结论，实际 " + withEvidence);

    String stdout = captured.toString(StandardCharsets.UTF_8);
    assertTrue(stdout.contains("命中结论：4 条"), "终端应打印命中条数，实际：" + stdout);
    assertTrue(stdout.contains("price_table_sample.xlsx:3"), "终端样例应带原文行号，实际：" + stdout);
  }

  @Test
  @DisplayName("结论表：UTF-8 BOM 开头，Excel 直接打开不乱码")
  void findingsCsvHasBom(@TempDir Path tempDir) throws Exception {
    Path out = tempDir.resolve("audit.csv");
    new AuditCommand()
        .execute(null, new String[] {"--file", SAMPLE_PATH, "--out", out.toString()});

    byte[] bytes = Files.readAllBytes(out);
    assertTrue(bytes.length > 3, "结论表不应为空");
    assertEquals((byte) 0xEF, bytes[0], "结论表应以 UTF-8 BOM 开头");
    assertEquals((byte) 0xBB, bytes[1], "结论表应以 UTF-8 BOM 开头");
    assertEquals((byte) 0xBF, bytes[2], "结论表应以 UTF-8 BOM 开头");
  }

  @Test
  @DisplayName("体检表：固定三列 metric / metric_value / metric_type")
  void metricsTableHasFixedThreeColumns(@TempDir Path tempDir) throws Exception {
    Path out = tempDir.resolve("audit.csv");
    Path metricsOut = tempDir.resolve("metrics.csv");
    new AuditCommand()
        .execute(
            null,
            new String[] {
              "--file", SAMPLE_PATH, "--out", out.toString(), "--metrics-out", metricsOut.toString()
            });

    List<String> lines = Files.readAllLines(metricsOut, StandardCharsets.UTF_8);
    assertEquals("metric,metric_value,metric_type", stripBom(lines.get(0)), "体检表应固定三列");
    assertTrue(lines.size() > 1, "体检表应有指标行");

    boolean hasSingle = false;
    boolean hasList = false;
    boolean hasMap = false;
    for (int i = 1; i < lines.size(); i++) {
      String[] cells = lines.get(i).split(",", -1);
      assertEquals(3, cells.length, "体检表每行应有 3 列，实际：" + lines.get(i));
      if (cells[2].equals(ResultsToTable.TYPE_SINGLE)) {
        hasSingle = true;
      }
      if (cells[2].equals(ResultsToTable.TYPE_LIST)) {
        hasList = true;
      }
      if (cells[2].equals(ResultsToTable.TYPE_MAP)) {
        hasMap = true;
      }
    }
    assertTrue(hasSingle, "体检表应含单值指标");
    assertTrue(hasList, "体检表应含列表指标");
    assertTrue(hasMap, "体检表应含映射指标");
  }

  @Test
  @DisplayName("体检指标：条目数、同码组数、失败行数与人工清点一致")
  void metricsMatchManualCount() throws IOException {
    AuditReport report = new AuditOperation().run(new File(SAMPLE_PATH));

    assertEquals(10, report.readResult().items().size(), "目录条目数应为 10");
    assertEquals(4, report.findingCount(), "命中结论应为 4 条（两组同码 × 两行）");
    assertEquals(
        2,
        report.metrics().getSimpleMetricValue("同码组数"),
        "同码组数应为 2");
    assertEquals(
        1,
        report.metrics().getSimpleMetricValue("取数失败行数"),
        "取数失败行数应为 1");
    assertEquals(
        1,
        report.metrics().getSimpleMetricValue("跳过空行数"),
        "跳过空行数应为 1");
    assertEquals(
        1,
        report.metrics().getSimpleMetricValue("跳过重复表头行数"),
        "跳过重复表头行数应为 1");
  }

  @Test
  @DisplayName("幂等：连续两次运行，结论表逐字节一致")
  void repeatedRunsProduceIdenticalOutput(@TempDir Path tempDir) throws Exception {
    Path first = tempDir.resolve("first.csv");
    Path second = tempDir.resolve("second.csv");

    new AuditCommand()
        .execute(null, new String[] {"--file", SAMPLE_PATH, "--out", first.toString()});
    new AuditCommand()
        .execute(null, new String[] {"--file", SAMPLE_PATH, "--out", second.toString()});

    assertTrue(
        java.util.Arrays.equals(Files.readAllBytes(first), Files.readAllBytes(second)),
        "同一份输入连续两次运行，产物应逐字节一致");
  }

  /** CSV 带 UTF-8 BOM，readAllLines 会把 BOM 读成首字符，比对前先剥掉。 */
  private static String stripBom(String line) {
    return line.startsWith("﻿") ? line.substring(1) : line;
  }

  @Test
  @DisplayName("参数缺失：报错点名缺哪个参数，不静默退出")
  void missingFileOptionFailsLoudly() {
    IllegalArgumentException error =
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> new AuditCommand().execute(null, new String[] {}));
    assertTrue(
        error.getMessage().contains("--file"), "报错应点名缺失参数，实际：" + error.getMessage());
  }

  @Test
  @DisplayName("价表文件不存在：报错点名路径，不静默退出")
  void missingFileFailsLoudly() {
    IllegalArgumentException error =
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> new AuditCommand().execute(null, new String[] {"--file", "不存在的价表.xlsx"}));
    assertTrue(
        error.getMessage().contains("不存在"), "报错应说明文件不存在，实际：" + error.getMessage());
  }
}
