package com.chaosforge.dictaudit.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 结构化日志：JSON 行字段齐备、按 batch_id 过滤、患者字段脱敏。 */
class StructuredLoggerTest {

  @Test
  @DisplayName("每条 JSON 行含 batch_id/stage/source_file/code/error_code/duration_ms/timestamp")
  void jsonLineHasAllFields(@TempDir Path temp) throws Exception {
    StructuredLogger logger = new StructuredLogger(temp);
    StructuredLogger.LogEntry entry =
        logger.log("B1", "AUDIT", "x.xlsx", "C1", "", 12L, "命中结论");

    String line = Files.readString(logger.logFile());
    assertTrue(line.contains("\"batch_id\":\"B1\""), line);
    assertTrue(line.contains("\"stage\":\"AUDIT\""), line);
    assertTrue(line.contains("\"source_file\":\"x.xlsx\""), line);
    assertTrue(line.contains("\"code\":\"C1\""), line);
    assertTrue(line.contains("\"error_code\":\"\""), line);
    assertTrue(line.contains("\"duration_ms\":12"), line);
    assertTrue(line.contains("\"timestamp\":\""), line);
    assertTrue(line.contains("\"message\":\""), line);
    assertTrue(line.endsWith("\n"), "一行一条，应以换行结尾");

    List<StructuredLogger.LogEntry> found = logger.query("B1");
    assertEquals(1, found.size());
    assertEquals(entry.timestamp(), found.get(0).timestamp());
    assertEquals("C1", found.get(0).code());
    assertEquals(12L, found.get(0).durationMs());
  }

  @Test
  @DisplayName("按 batch_id 过滤：只返回该批次的日志")
  void filtersByBatchId(@TempDir Path temp) {
    StructuredLogger logger = new StructuredLogger(temp);
    logger.log("B1", "INGEST", "a.xlsx", null, "", 1L, "取数一");
    logger.log("B1", "AUDIT", "a.xlsx", "C1", "", 2L, "体检一");
    logger.log("B2", "SUBMIT", "b.xlsx", "C2", "E-SUBMIT-422", 3L, "提交失败");

    assertEquals(2, logger.query("B1").size());
    assertEquals(1, logger.query("B2").size());
    assertEquals(0, logger.query("B-MISSING").size());
    assertEquals(3, logger.all().size());
    assertEquals("E-SUBMIT-422", logger.query("B2").get(0).errorCode());
  }

  @Test
  @DisplayName("脱敏：日志全文扫描不含手机号、身份证号、患者姓名、病历号")
  void sanitizesPatientIdentifiers(@TempDir Path temp) throws Exception {
    StructuredLogger logger = new StructuredLogger(temp);
    logger.log(
        "B1",
        "AUDIT",
        "price.xlsx",
        "C1",
        "",
        5L,
        "患者张三 13812345678 病历号 MZ20260101 身份证 110101199001011234 就诊号 12345678");

    String content = Files.readString(logger.logFile());
    assertFalse(content.contains("13812345678"));
    assertFalse(content.contains("110101199001011234"));
    assertFalse(content.contains("张三"));
    assertFalse(content.contains("MZ20260101"));
    assertFalse(StructuredLogger.containsPii(content), "日志全文不得含患者可识别字段");
    assertTrue(content.contains("[已脱敏]"));

    String clean = logger.query("B1").get(0).message();
    assertFalse(StructuredLogger.containsPii(clean));
    assertTrue(clean.contains("[已脱敏]"), "脱敏占位符应可见，便于人工确认已遮蔽");
  }

  @Test
  @DisplayName("转义：消息中的引号与换行可被完整读回")
  void escapesQuotesAndNewlines(@TempDir Path temp) {
    StructuredLogger logger = new StructuredLogger(temp);
    String message = "含\"引号\"、\\反斜杠与\n换行";
    logger.log("B1", "AUDIT", "x.xlsx", null, "", 1L, message);
    assertEquals(message, logger.query("B1").get(0).message());
  }
}
