package com.chaosforge.dictaudit.support;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * 价表样例的生成器（测试夹具）。
 *
 * <p>样例按真实导出形态造，不是「干净表格」：
 *
 * <ul>
 *   <li>两行表头——第 1 行是分组标题（横向合并），第 2 行才是列名
 *   <li>合并单元格——「上级编码」列父子两行合并，取数时必须向下回填，否则层级字段丢失
 *   <li>生僻字——含 GBK 装不下的字符（𬭸、龘、靐），检验归一与导出不会把它们弄坏
 *   <li>空行与重复表头行——取数时要跳过并计数，不能当成目录条目
 *   <li>脏行——缺「项目编码」，取数时要报错而不是猜一个
 *   <li>两组同码条目——R1 同码重复判定的正样本
 * </ul>
 */
public final class SampleFixtureBuilder {

  /** 列名（表头行，第 2 行）。 */
  public static final String[] HEADERS = {
    "项目编码",
    "项目名称",
    "别名",
    "上级编码",
    "类别编码",
    "国家编码",
    "项目内涵",
    "状态",
    "价格",
    "版本"
  };

  private SampleFixtureBuilder() {}

  /**
   * @param args 可选：输出文件路径，默认 tests/samples/price_table_sample.xlsx
   * @throws Exception 写文件失败
   */
  public static void main(String[] args) throws Exception {
    String target =
        args.length > 0
            ? args[0]
            : "tests/samples/price_table_sample.xlsx";
    File file = new File(target);
    File parent = file.getParentFile();
    if (parent != null && !parent.exists() && !parent.mkdirs()) {
      throw new IllegalStateException("无法创建目录：" + parent.getPath());
    }
    try (OutputStream out = new FileOutputStream(file);
        Workbook workbook = new XSSFWorkbook()) {
      writeSample(workbook);
      workbook.write(out);
    }
    System.out.println("样例价表已生成：" + file.getPath());
  }

  /**
   * @param workbook 目标工作簿
   */
  public static void writeSample(Workbook workbook) {
    Sheet sheet = workbook.createSheet("医疗收费项目目录");

    CellStyle headerStyle = workbook.createCellStyle();
    Font bold = workbook.createFont();
    bold.setBold(true);
    headerStyle.setFont(bold);

    // 第 1 行：分组表头（横向合并）
    Row groupRow = sheet.createRow(0);
    Cell groupLeft = groupRow.createCell(0);
    groupLeft.setCellValue("医疗收费项目目录（2024年版）");
    for (int col = 1; col <= 4; col++) {
      groupRow.createCell(col).setCellValue("");
    }
    Cell groupRight = groupRow.createCell(5);
    groupRight.setCellValue("医保口径补充信息");
    for (int col = 6; col <= 9; col++) {
      groupRow.createCell(col).setCellValue("");
    }
    sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(0, 0, 0, 4));
    sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(0, 0, 5, 9));

    // 第 2 行：真正的列名
    Row headerRow = sheet.createRow(1);
    for (int col = 0; col < HEADERS.length; col++) {
      Cell cell = headerRow.createCell(col);
      cell.setCellValue(HEADERS[col]);
      cell.setCellStyle(headerStyle);
    }

    int row = 2;

    // 一般诊察费（父子两条，同码 —— R1 命中组 1）
    dataRow(
        sheet,
        row++,
        "010101001",
        "一般诊察费",
        "",
        "010101000",
        "0101",
        "010101001",
        "包括诊察、门诊病历书写等",
        "启用",
        "15.00",
        "2024年版");
    dataRow(
        sheet,
        row++,
        "010101001",
        "一般诊察费（普通门诊）",
        "普通门诊诊察费",
        "010101000",
        "0101",
        "010101001",
        "包括诊察、门诊病历书写等",
        "启用",
        "15.00",
        "2024年版");

    // 住院诊察费
    dataRow(
        sheet,
        row++,
        "010101002",
        "住院诊察费",
        "",
        "010101000",
        "0101",
        "010101002",
        "含住院期间的医师查房与病情记录",
        "启用",
        "25.00",
        "2024年版");

    // 血常规（两条同码 —— R1 命中组 2）
    dataRow(
        sheet,
        row++,
        "020201001",
        "血常规检验",
        "血常规五分类",
        "020201000",
        "0202",
        "020201001",
        "含血细胞分析，不含其他检验项目",
        "启用",
        "28.00",
        "2024年版");
    dataRow(
        sheet,
        row++,
        "020201001",
        "血常规检查",
        "",
        "020201000",
        "0202",
        "020201001",
        "含血细胞分析，不含其他检验项目",
        "启用",
        "28.00",
        "2024年版");

    // 静脉输液（父子两行，上级编码列合并 —— 检验合并单元格回填）
    int mergeStartRow = row;
    dataRow(
        sheet,
        row++,
        "030301001",
        "静脉输液",
        "",
        "030301000",
        "0303",
        "030301001",
        "包括静脉穿刺、输液、留置针护理",
        "启用",
        "12.00",
        "2024年版");
    dataRow(
        sheet,
        row++,
        "030301002",
        "静脉留置针穿刺",
        "",
        null,
        "0303",
        "030301002",
        "含留置针穿刺及固定护理",
        "启用",
        "6.00",
        "2024年版");
    sheet.addMergedRegion(
        new org.apache.poi.ss.util.CellRangeAddress(mergeStartRow, mergeStartRow + 1, 3, 3));

    // 空行（取数时应跳过并计数）
    sheet.createRow(row++);

    // 重复表头行（导出时常见，取数时应跳过并计数）
    Row repeatedHeader = sheet.createRow(row++);
    for (int col = 0; col < HEADERS.length; col++) {
      repeatedHeader.createCell(col).setCellValue(HEADERS[col]);
    }

    // 生僻字条目（GBK 装不下的字符）
    dataRow(
        sheet,
        row++,
        "040401001",
        "𬭸苗医体质辨识",
        "苗医体质辨识",
        "040401000",
        "0404",
        "040401001",
        "含体质辨识与调养建议",
        "启用",
        "88.00",
        "2024年版");
    dataRow(
        sheet,
        row++,
        "040401002",
        "龘靐动态心电监测",
        "",
        "040401000",
        "0404",
        "040401002",
        "含24小时动态心电记录与报告",
        "启用",
        "120.00",
        "2024年版");

    // 脏行：缺「项目编码」（取数应报错而不是猜一个）
    dataRow(sheet, row++, "", "缺编码的脏行", "", "", "", "", "", "启用", "10.00", "2024年版");

    // 停用条目
    dataRow(
        sheet,
        row++,
        "050501001",
        "普通床位费",
        "",
        "050501000",
        "0505",
        "050501001",
        "按床日计费",
        "停用",
        "35.00",
        "2024年版");

    for (int col = 0; col < HEADERS.length; col++) {
      sheet.setColumnWidth(col, 22 * 256);
    }
  }

  private static void dataRow(
      Sheet sheet,
      int rowIndex,
      String code,
      String name,
      String aliases,
      String parentCode,
      String categoryCode,
      String officialCode,
      String content,
      String status,
      String price,
      String version) {
    Row row = sheet.createRow(rowIndex);
    String[] values = {
      code, name, aliases, parentCode, categoryCode, officialCode, content, status, price, version
    };
    for (int col = 0; col < values.length; col++) {
      Cell cell = row.createCell(col);
      cell.setCellValue(values[col] == null ? "" : values[col]);
    }
  }
}
