package com.chaosforge.dictaudit.submit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Action;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** xlsx 导出 10 条：行数、字段齐全、action 分布、与提交一致性、回执页契约、JSON Schema。 */
class ChangeOrderExportTest {

  @TempDir
  Path tempDir;

  private static final Action[] ACTIONS = {
      Action.MERGE, Action.RENAME, Action.DISABLE, Action.REPARENT
  };

  private static List<ChangeOrder> tenOrders(String batchId) {
    List<ChangeOrder> orders = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      String code = String.format("%09d", i + 1);
      orders.add(SubmitFixtures.checked(batchId, code, ACTIONS[i % ACTIONS.length],
          ACTIONS[i % ACTIONS.length] == Action.MERGE || ACTIONS[i % ACTIONS.length] == Action.REPARENT
              ? String.format("%09d", 100 + i) : null));
    }
    return orders;
  }

  @Test
  void exportTenOrders_rowCountAndFieldsAreComplete() throws Exception {
    List<ChangeOrder> orders = tenOrders("B-10");
    Path file = ChangeOrderExport.export(tempDir, "B-10", orders);

    assertTrue(file.getFileName().toString().contains("B-10"));
    assertTrue(Files.size(file) > 0);
    try (InputStream in = Files.newInputStream(file); XSSFWorkbook workbook = new XSSFWorkbook(in)) {
      Sheet sheet = workbook.getSheet("字典调整单");
      assertEquals(11, sheet.getPhysicalNumberOfRows());
      Row header = sheet.getRow(0);
      for (int col = 0; col < ChangeOrderExport.HEADERS.size(); col++) {
        assertEquals(ChangeOrderExport.HEADERS.get(col), header.getCell(col).getStringCellValue());
      }
      List<List<String>> expected = ChangeOrderExport.rows(orders);
      for (int i = 0; i < orders.size(); i++) {
        Row row = sheet.getRow(i + 1);
        assertEquals(ChangeOrderExport.HEADERS.size(), row.getPhysicalNumberOfCells(),
            "第 " + (i + 1) + " 条字段数必须齐全");
        List<String> cells = expected.get(i);
        for (int col = 0; col < cells.size(); col++) {
          assertEquals(cells.get(col), row.getCell(col).getStringCellValue(),
              "第 " + (i + 1) + " 条第 " + col + " 列不应为空或错位");
        }
      }
    }
  }

  @Test
  void actionDistribution_matchesTenOrders() {
    Map<String, Integer> distribution = ChangeOrderExport.actionDistribution(tenOrders("B-10"));
    assertEquals(3, distribution.get("merge"));
    assertEquals(3, distribution.get("rename"));
    assertEquals(2, distribution.get("disable"));
    assertEquals(2, distribution.get("reparent"));
    assertEquals(10, distribution.values().stream().mapToInt(Integer::intValue).sum());
  }

  @Test
  void assertConsistent_comparesCountDistributionAndKeys() {
    List<ChangeOrder> orders = tenOrders("B-10");
    ChangeOrderExport.assertConsistent(orders, tenOrders("B-10"));

    assertThrows(IllegalStateException.class,
        () -> ChangeOrderExport.assertConsistent(orders, orders.subList(0, 9)));
    List<ChangeOrder> mutated = new ArrayList<>(orders);
    // 分布相同但其中一条的项目码变了（幂等键随之变化），必须被抓住
    mutated.set(0, SubmitFixtures.checked("B-10", "999999999", Action.MERGE, "000000100"));
    assertThrows(IllegalStateException.class,
        () -> ChangeOrderExport.assertConsistent(orders, mutated));
  }

  @Test
  void receiptPageData_hasSixFieldsFromResponseAndLocalState() {
    Receipt receipt = new Receipt("RC-9", "pending_review", "http://review/9",
        Instant.parse("2026-01-03T00:00:00Z"));
    ChangeOrderExport.ReceiptPageData page = ChangeOrderExport.ReceiptPageData.from(
        receipt, "E-SUBMIT-422：字段校验失败", "死信队列：1 条");

    assertEquals("RC-9", page.receiptNo());
    assertEquals("pending_review", page.status());
    assertEquals("2026-01-03T00:00:00Z", page.acceptedAt());
    assertEquals("http://review/9", page.reviewUrl());
    assertEquals("E-SUBMIT-422：字段校验失败", page.failureReason());
    assertEquals("死信队列：1 条", page.deadLetterEntry());
    assertEquals("", ChangeOrderExport.ReceiptPageData.from(receipt).failureReason());
  }

  @Test
  void schemaResource_matchesOutboundFields() throws Exception {
    String schema = Files.readString(
        Path.of("src/main/resources/change-order-schema.json"), StandardCharsets.UTF_8);
    for (String field : ChangeOrderExport.HEADERS) {
      assertTrue(schema.contains("\"" + field + "\""), "Schema 缺字段 " + field);
    }
    assertTrue(schema.contains("\"enum\": [\"merge\", \"rename\", \"disable\", \"reparent\"]")
        || schema.replaceAll("\\s+", "")
            .contains("\"enum\":[\"merge\",\"rename\",\"disable\",\"reparent\"]"));
    assertTrue(schema.contains("receiptPageData"));
    assertFalse(schema.contains("test-token"));
  }
}
