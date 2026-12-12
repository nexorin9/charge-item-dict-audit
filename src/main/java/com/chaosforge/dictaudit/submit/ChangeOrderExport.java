package com.chaosforge.dictaudit.submit;

import com.chaosforge.dictaudit.model.Action;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * 《字典调整单》xlsx 导出与回执页数据契约。
 *
 * <p>导出字段、JSON Schema（src/main/resources/change-order-schema.json）与出站 body
 * 共用同一份字段规范（spec.md §2）；basis_source 列即依据条款原文。办理人拿到的是能直接
 * 收的表，界面与导出不各写一套字段。
 */
public final class ChangeOrderExport {

  /** 表头（与出站 body 字段一一对应；basis_source 为依据条款原文列）。 */
  public static final List<String> HEADERS = List.of(
      "batch_id", "change_ref", "code", "code_keep", "action", "target_code",
      "basis_rule", "basis_source", "source_file", "source_row",
      "operator_confirmed", "submitted_at");

  private ChangeOrderExport() {}

  /** 导出到指定目录，文件名带批次号。 */
  public static Path export(Path outDir, String batchId, List<ChangeOrder> orders) throws IOException {
    Objects.requireNonNull(outDir, "outDir 不能为空");
    if (batchId == null || batchId.isBlank()) {
      throw new IllegalArgumentException("batchId 不能为空：导出文件名必须带批次号");
    }
    Files.createDirectories(outDir);
    Path file = outDir.resolve("字典调整单_" + batchId + ".xlsx");
    write(file, orders);
    return file;
  }

  /** 写工作簿：首行表头 + 一条一行。 */
  public static void write(Path file, List<ChangeOrder> orders) throws IOException {
    Objects.requireNonNull(file, "file 不能为空");
    Objects.requireNonNull(orders, "orders 不能为空");
    Path parent = file.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    try (Workbook workbook = new XSSFWorkbook()) {
      Sheet sheet = workbook.createSheet("字典调整单");
      Row header = sheet.createRow(0);
      for (int col = 0; col < HEADERS.size(); col++) {
        header.createCell(col).setCellValue(HEADERS.get(col));
      }
      List<List<String>> data = rows(orders);
      for (int i = 0; i < data.size(); i++) {
        Row row = sheet.createRow(i + 1);
        List<String> cells = data.get(i);
        for (int col = 0; col < cells.size(); col++) {
          Cell cell = row.createCell(col);
          cell.setCellValue(cells.get(col) == null ? "" : cells.get(col));
        }
      }
      for (int col = 0; col < HEADERS.size(); col++) {
        sheet.setColumnWidth(col, 22 * 256);
      }
      try (var out = Files.newOutputStream(file)) {
        workbook.write(out);
      }
    }
  }

  /** @return 每条调整单一行，列序与 {@link #HEADERS} 一致 */
  public static List<List<String>> rows(List<ChangeOrder> orders) {
    Objects.requireNonNull(orders, "orders 不能为空");
    List<List<String>> rows = new ArrayList<>(orders.size());
    for (ChangeOrder order : orders) {
      rows.add(List.of(
          order.batchId(),
          order.changeRef(),
          order.code(),
          order.codeKeep() == null ? "" : order.codeKeep(),
          order.action().code(),
          order.targetCode(),
          order.basisRule(),
          order.basisSource(),
          order.sourceFile(),
          Integer.toString(order.sourceRow()),
          Boolean.toString(order.operatorConfirmed()),
          order.submittedAt() == null ? "" : order.submittedAt().toString()));
    }
    return rows;
  }

  /** @return action 分布统计（merge/rename/disable/reparent） */
  public static Map<String, Integer> actionDistribution(List<ChangeOrder> orders) {
    Objects.requireNonNull(orders, "orders 不能为空");
    Map<String, Integer> distribution = new LinkedHashMap<>();
    for (Action action : Action.values()) {
      distribution.put(action.code(), 0);
    }
    for (ChangeOrder order : orders) {
      String code = order.action().code();
      distribution.put(code, distribution.getOrDefault(code, 0) + 1);
    }
    return distribution;
  }

  /**
   * 导出与提交一致性断言：条数、action 分布、逐条幂等键多重集必须一致。
   *
   * @throws IllegalStateException 任一维不一致时给出中文差异说明
   */
  public static void assertConsistent(List<ChangeOrder> exported, List<ChangeOrder> submitted) {
    Objects.requireNonNull(exported, "exported 不能为空");
    Objects.requireNonNull(submitted, "submitted 不能为空");
    if (exported.size() != submitted.size()) {
      throw new IllegalStateException(
          "导出与提交条数不一致：导出 " + exported.size() + " 条，提交 " + submitted.size() + " 条");
    }
    Map<String, Integer> exportedActions = actionDistribution(exported);
    Map<String, Integer> submittedActions = actionDistribution(submitted);
    if (!exportedActions.equals(submittedActions)) {
      throw new IllegalStateException(
          "导出与提交 action 分布不一致：导出 " + exportedActions + "，提交 " + submittedActions);
    }
    Map<String, Integer> exportedKeys = new LinkedHashMap<>();
    for (ChangeOrder order : exported) {
      String key = OutboundClient.idempotencyKey(order);
      exportedKeys.put(key, exportedKeys.getOrDefault(key, 0) + 1);
    }
    Map<String, Integer> submittedKeys = new LinkedHashMap<>();
    for (ChangeOrder order : submitted) {
      String key = OutboundClient.idempotencyKey(order);
      submittedKeys.put(key, submittedKeys.getOrDefault(key, 0) + 1);
    }
    if (!exportedKeys.equals(submittedKeys)) {
      throw new IllegalStateException("导出与提交逐条幂等键不一致，存在张冠李戴的调整单");
    }
  }

  /** 回执页数据契约：回执号 / 状态 / 受理时间 / 审核地址 / 失败原因 / 死信入口。 */
  public static final class ReceiptPageData {
    private final String receiptNo;
    private final String status;
    private final String acceptedAt;
    private final String reviewUrl;
    private final String failureReason;
    private final String deadLetterEntry;

    public ReceiptPageData(String receiptNo, String status, String acceptedAt, String reviewUrl,
                           String failureReason, String deadLetterEntry) {
      this.receiptNo = receiptNo;
      this.status = status;
      this.acceptedAt = acceptedAt;
      this.reviewUrl = reviewUrl;
      this.failureReason = failureReason;
      this.deadLetterEntry = deadLetterEntry;
    }

    /** 四字段来自出站响应；失败原因与死信入口为空表示无失败条目。 */
    public static ReceiptPageData from(Receipt receipt) {
      return from(receipt, "", "");
    }

    public static ReceiptPageData from(Receipt receipt, String failureReason,
                                       String deadLetterEntry) {
      Objects.requireNonNull(receipt, "receipt 不能为空");
      return new ReceiptPageData(
          receipt.receiptNo(),
          receipt.status(),
          receipt.acceptedAt() == null ? "" : receipt.acceptedAt().toString(),
          receipt.reviewUrl(),
          failureReason == null ? "" : failureReason,
          deadLetterEntry == null ? "" : deadLetterEntry);
    }

    public String receiptNo() { return receiptNo; }
    public String status() { return status; }
    public String acceptedAt() { return acceptedAt; }
    public String reviewUrl() { return reviewUrl; }
    public String failureReason() { return failureReason; }
    public String deadLetterEntry() { return deadLetterEntry; }
  }
}
