package com.chaosforge.dictaudit.io;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;

/**
 * 价表读取：HIS 导出的 xlsx → 统一的 {@link ChargeItem} 列表。
 *
 * <p>真实导出里常见的毛病，这里都要扛得住：两行表头、合并单元格、空行、重复表头行、
 * 缺列、生僻字。
 *
 * <p>处理口径：
 *
 * <ul>
 *   <li>表头探测——前 3 行里取「命中必需列名最多」的那行作表头；多余表头行不计入条目并计数上报。
 *   <li>合并单元格——读取合并区域后向下回填，保证父子层级字段不丢。
 *   <li>空行与缺必需值的行——跳过并计数，进失败列表，不静默丢数据。
 * </ul>
 */
public final class PriceTableReader {

  /** 必需列（导出里的显示列名）：收费项目码。 */
  public static final String COLUMN_CODE = "项目编码";
  /** 必需列（导出里的显示列名）：项目名称。 */
  public static final String COLUMN_NAME = "项目名称";

  /** 内部字段名：收费项目码（spec.md §2）。 */
  public static final String FIELD_CODE = "code";
  /** 内部字段名：项目名称（spec.md §2）。 */
  public static final String FIELD_NAME = "name";

  private static final int HEADER_PROBE_ROWS = 3;

  /** 列名 → 规范字段名 的别名表（院内导出表头五花八门）。 */
  private static final Map<String, String> COLUMN_ALIASES = new LinkedHashMap<>();

  static {
    // 收费项目码
    alias(FIELD_CODE, "项目编码", "收费项目编码", "项目代码", "收费编码", "编码", "代码", "code");
    // 项目名称
    alias(FIELD_NAME, "项目名称", "收费项目名称", "项目名", "名称", "name");
    // 别名
    alias("aliases", "别名", "曾用名", "其他名称", "别名/曾用名");
    // 上级编码
    alias("parentCode", "上级编码", "上级项目编码", "父级编码", "父编码", "上级项目码", "parent_code");
    // 类别编码
    alias("categoryCode", "类别编码", "收费类别编码", "类别码", "收费类别", "category_code");
    // 官方编码
    alias("officialCode", "国家编码", "官方编码", "医保编码", "国家项目编码", "official_code");
    // 项目内涵
    alias("content", "项目内涵", "内涵", "项目内容", "收费内涵", "content");
    // 状态
    alias("status", "状态", "启用状态", "有效标志", "status");
    // 价格
    alias("price", "价格", "单价", "价格(元)", "价格（元）", "price");
    // 版本
    alias("sourceVersion", "版本", "目录版本", "价表版本", "版本号", "source_version");
  }

  private static void alias(String field, String... headerNames) {
    for (String headerName : headerNames) {
      COLUMN_ALIASES.put(headerName, field);
    }
  }

  /**
   * @param file 价表文件（xlsx）
   * @return 取数结果
   * @throws IOException 文件不可读或格式无法解析
   */
  public ReadResult read(File file) throws IOException {
    try (InputStream in = Files.newInputStream(file.toPath());
        Workbook workbook = WorkbookFactory.create(in)) {
      Sheet sheet = workbook.getSheetAt(0);
      return readSheet(sheet, file.getName(), SourceKind.FILE_DROP);
    }
  }

  /**
   * @param sheet 工作表
   * @param sourceFile 来源文件名
   * @param sourceKind 取数形态
   * @return 取数结果
   */
  public ReadResult readSheet(Sheet sheet, String sourceFile, SourceKind sourceKind) {
    List<ChargeItem> items = new ArrayList<>();
    List<ReadResult.Failure> failures = new ArrayList<>();
    List<String> warnings = new ArrayList<>();

    Map<String, Integer> headerColumns = detectHeader(sheet);
    if (headerColumns.isEmpty()) {
      throw new IllegalArgumentException(
          "价表前 "
              + HEADER_PROBE_ROWS
              + " 行里没找到表头：至少要有「"
              + COLUMN_CODE
              + "」与「「"
              + COLUMN_NAME
              + "」两列，实际见到的列名："
              + describeFirstRow(sheet));
    }
    int headerRowNumber = headerColumns.get("__headerRow__");

    backfillMergedCells(sheet);

    int skippedBlankRows = 0;
    int skippedRepeatedHeaderRows = 0;
    String sourceVersion = "";

    for (int rowIndex = headerRowNumber + 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
      Row row = sheet.getRow(rowIndex);
      if (row == null || isBlankRow(row)) {
        skippedBlankRows++;
        continue;
      }
      String code = cellText(row, headerColumns.get(FIELD_CODE));
      String name = cellText(row, headerColumns.get(FIELD_NAME));
      if (code.isEmpty() && name.isEmpty()) {
        skippedBlankRows++;
        continue;
      }
      if (isRepeatedHeaderRow(code, name)) {
        skippedRepeatedHeaderRows++;
        continue;
      }
      if (code.isEmpty()) {
        failures.add(
            new ReadResult.Failure(
                rowIndex + 1,
                "MISSING_CODE",
                "第 " + (rowIndex + 1) + " 行缺少「" + COLUMN_CODE + "」，该行未计入目录条目"));
        continue;
      }
      if (name.isEmpty()) {
        failures.add(
            new ReadResult.Failure(
                rowIndex + 1,
                "MISSING_NAME",
                "第 " + (rowIndex + 1) + " 行缺少「" + COLUMN_NAME + "」，该行未计入目录条目"));
        continue;
      }

      String version = cellText(row, headerColumns.get("sourceVersion"));
      if (!version.isEmpty()) {
        sourceVersion = version;
      }

      try {
        items.add(toChargeItem(row, headerColumns, code, name, sourceFile, rowIndex + 1, sourceVersion, sourceKind));
      } catch (RuntimeException e) {
        failures.add(
            new ReadResult.Failure(
                rowIndex + 1,
                "PARSE_FAILED",
                "第 " + (rowIndex + 1) + " 行解析失败：" + e.getMessage()));
      }
    }

    if (skippedBlankRows > 0) {
      warnings.add("跳过空行 " + skippedBlankRows + " 行");
    }
    if (skippedRepeatedHeaderRows > 0) {
      warnings.add("跳过重复表头行 " + skippedRepeatedHeaderRows + " 行");
    }
    if (!failures.isEmpty()) {
      warnings.add("失败行 " + failures.size() + " 行（详见取数失败清单）");
    }

    return new ReadResult(items, failures, warnings, headerRowNumber + 1, sourceVersion);
  }

  private ChargeItem toChargeItem(
      Row row,
      Map<String, Integer> headerColumns,
      String code,
      String name,
      String sourceFile,
      int sourceRow,
      String sourceVersion,
      SourceKind sourceKind) {
    ChargeItem.Builder builder =
        ChargeItem.builder()
            .code(code.trim())
            .name(NameNormalizer.normalize(name))
            .rawName(name.trim())
            .aliases(splitAliases(cellText(row, headerColumns.get("aliases"))))
            .parentCode(cellText(row, headerColumns.get("parentCode")))
            .categoryCode(cellText(row, headerColumns.get("categoryCode")))
            .officialCode(cellText(row, headerColumns.get("officialCode")))
            .content(cellText(row, headerColumns.get("content")))
            .status(Status.parse(cellText(row, headerColumns.get("status"))))
            .price(parsePrice(cellText(row, headerColumns.get("price"))))
            .source(new SourceRef(sourceFile, sourceRow, sourceVersion, sourceKind));
    return builder.build();
  }

  private static BigDecimal parsePrice(String raw) {
    if (raw == null || raw.trim().isEmpty()) {
      return null;
    }
    try {
      return new BigDecimal(raw.trim());
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private static List<String> splitAliases(String raw) {
    if (raw == null || raw.trim().isEmpty()) {
      return List.of();
    }
    List<String> aliases = new ArrayList<>();
    for (String part : raw.split("[、,，;；/／|]")) {
      String trimmed = part.trim();
      if (!trimmed.isEmpty()) {
        aliases.add(trimmed);
      }
    }
    return aliases;
  }

  /**
   * 表头探测：前 3 行里取「命中列名最多」的一行。
   *
   * @return 列名 → 列下标 的映射，另含 "__headerRow__" → 表头行下标
   */
  private Map<String, Integer> detectHeader(Sheet sheet) {
    Map<String, Integer> best = new LinkedHashMap<>();
    int bestRow = -1;
    int lastProbe = Math.min(HEADER_PROBE_ROWS - 1, sheet.getLastRowNum());
    for (int rowIndex = 0; rowIndex <= lastProbe; rowIndex++) {
      Row row = sheet.getRow(rowIndex);
      if (row == null) {
        continue;
      }
      Map<String, Integer> candidate = new LinkedHashMap<>();
      for (int cellIndex = 0; cellIndex < row.getLastCellNum(); cellIndex++) {
        String headerText = cellText(row, cellIndex);
        if (headerText.isEmpty()) {
          continue;
        }
        String field = COLUMN_ALIASES.get(headerText.trim());
        if (field != null && !candidate.containsKey(field)) {
          candidate.put(field, cellIndex);
        }
      }
      if (candidate.size() > best.size()) {
        best = candidate;
        bestRow = rowIndex;
      }
    }
    if (bestRow >= 0 && best.containsKey(FIELD_CODE) && best.containsKey(FIELD_NAME)) {
      best.put("__headerRow__", bestRow);
      return best;
    }
    return new LinkedHashMap<>();
  }

  /**
   * 合并单元格回填：把合并区域左上角的值向下回填，保证父子层级字段不丢。
   */
  private void backfillMergedCells(Sheet sheet) {
    for (CellRangeAddress range : sheet.getMergedRegions()) {
      if (range.getFirstRow() == range.getLastRow()) {
        continue;
      }
      Row first = sheet.getRow(range.getFirstRow());
      if (first == null) {
        continue;
      }
      for (int col = range.getFirstColumn(); col <= range.getLastColumn(); col++) {
        String value = cellText(first, col);
        if (value.isEmpty()) {
          continue;
        }
        for (int rowIndex = range.getFirstRow() + 1; rowIndex <= range.getLastRow(); rowIndex++) {
          Row target = sheet.getRow(rowIndex);
          if (target == null) {
            target = sheet.createRow(rowIndex);
          }
          Cell cell = target.getCell(col);
          if (cell == null || cell.getCellType() == CellType.BLANK || isEmptyStringCell(cell)) {
            Cell created = target.createCell(col, CellType.STRING);
            created.setCellValue(value);
          }
        }
      }
    }
  }

  /** @return 单元格是否为「有类型但内容为空」的字符串格（合并区域里常见） */
  private static boolean isEmptyStringCell(Cell cell) {
    return cell.getCellType() == CellType.STRING && cell.getStringCellValue().trim().isEmpty();
  }

  private static boolean isBlankRow(Row row) {    for (int cellIndex = 0; cellIndex < row.getLastCellNum(); cellIndex++) {
      if (!cellText(row, cellIndex).isEmpty()) {
        return false;
      }
    }
    return true;
  }

  private static boolean isRepeatedHeaderRow(String code, String name) {
    String trimmedCode = code.trim();
    String trimmedName = name.trim();
    return trimmedCode.equals(COLUMN_CODE) || trimmedCode.equals("项目代码") || trimmedCode.equals("编码")
        || trimmedName.equals(COLUMN_NAME) || trimmedName.equals("收费项目名称") || trimmedName.equals("名称");
  }

  private static String cellText(Row row, Integer columnIndex) {
    if (row == null || columnIndex == null) {
      return "";
    }
    Cell cell = row.getCell(columnIndex);
    if (cell == null) {
      return "";
    }
    switch (cell.getCellType()) {
      case STRING:
        return cell.getStringCellValue().trim();
      case NUMERIC:
        double numeric = cell.getNumericCellValue();
        if (numeric == Math.floor(numeric) && !Double.isInfinite(numeric)) {
          return String.valueOf((long) numeric);
        }
        return String.valueOf(numeric);
      case BOOLEAN:
        return String.valueOf(cell.getBooleanCellValue());
      case FORMULA:
        try {
          return cell.getStringCellValue().trim();
        } catch (RuntimeException e) {
          return "";
        }
      default:
        return "";
    }
  }

  private static String describeFirstRow(Sheet sheet) {
    Row row = sheet.getRow(0);
    if (row == null) {
      return "（空）";
    }
    List<String> names = new ArrayList<>();
    for (int cellIndex = 0; cellIndex < row.getLastCellNum(); cellIndex++) {
      String text = cellText(row, cellIndex);
      names.add(text.isEmpty() ? "（空列）" : text);
    }
    return String.join(" / ", names);
  }

  /** @return 列名别名表（只读），供文档与测试核对 */
  public static Map<String, String> columnAliases() {
    return Collections.unmodifiableMap(new HashMap<>(COLUMN_ALIASES));
  }

  /** @return 必需列名 */
  public static List<String> requiredColumns() {
    return Arrays.asList(COLUMN_CODE, COLUMN_NAME);
  }

  /** @return 供引用单元格地址的辅助方法（调试用） */
  static String address(int rowIndex, int columnIndex) {
    return new CellReference(rowIndex, columnIndex).formatAsString();
  }
}
