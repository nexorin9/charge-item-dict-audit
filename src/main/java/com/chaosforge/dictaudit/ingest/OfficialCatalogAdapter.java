package com.chaosforge.dictaudit.ingest;

import com.chaosforge.dictaudit.errors.ErrorCodes;
import com.chaosforge.dictaudit.io.PriceTableReader;
import com.chaosforge.dictaudit.io.ReadResult;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 取数形态四：省·市《医疗服务价格项目目录》公开 xlsx。
 *
 * <p>六列口径：项目编码 / 名称 / 项目内涵 / 除外内容 / 计价单位 / 价格。
 * 国家码按 9 位数字解析；院内码 ↔ 国家码映射列缺失时报 E-CATALOG-MAP 并标 scope_conflict；
 * 版本与目标统筹区口径不一致时报 E-CATALOG-SCOPE——都不静默吞掉。
 *
 * <p>条目字段映射复用 {@link PriceTableReader#readSheet}，保证与文件投递路解释一致；
 * 这里的额外职责只是官方目录特有的六列校验、9 位码与版本口径检查。
 */
public final class OfficialCatalogAdapter implements ChargeItemSource {

  /** 验收要求的六列字段清单。 */
  public static final List<String> SIX_COLUMNS =
      List.of("项目编码", "名称", "项目内涵", "除外内容", "计价单位", "价格");

  private static final String DEFAULT_VERSION = "2024年版";
  private static final String OFFICIAL_CODE_PATTERN = "\\d{9}";
  private static final List<String> MAPPING_COLUMN_NAMES =
      List.of("国家编码", "官方编码", "医保编码", "国家项目编码", "official_code", "院内映射码", "映射码");

  private final Path file;
  private final String expectedVersion;

  /** 从环境变量构造：目录文件来自 OFFICIAL_CATALOG_FILE，口径版本来自 OFFICIAL_CATALOG_VERSION。 */
  public OfficialCatalogAdapter() {
    this(
        Paths.get(System.getenv("OFFICIAL_CATALOG_FILE") == null
            || System.getenv("OFFICIAL_CATALOG_FILE").trim().isEmpty()
            ? "data/official_catalog/official_catalog.xlsx"
            : System.getenv("OFFICIAL_CATALOG_FILE").trim()),
        System.getenv("OFFICIAL_CATALOG_VERSION") == null
            || System.getenv("OFFICIAL_CATALOG_VERSION").trim().isEmpty()
            ? DEFAULT_VERSION
            : System.getenv("OFFICIAL_CATALOG_VERSION").trim());
  }

  /** 可注入文件的构造重载。 */
  public OfficialCatalogAdapter(Path file) {
    this(file, DEFAULT_VERSION);
  }

  /** 可注入文件与口径版本的构造重载。 */
  public OfficialCatalogAdapter(Path file, String expectedVersion) {
    this.file = file;
    this.expectedVersion = expectedVersion == null || expectedVersion.trim().isEmpty()
        ? DEFAULT_VERSION
        : expectedVersion.trim();
  }

  /** 兼容 File 入参。 */
  public OfficialCatalogAdapter(File file) {
    this(file == null ? null : file.toPath(), DEFAULT_VERSION);
  }

  @Override
  public String name() {
    return "官方公开目录";
  }

  @Override
  public List<ChargeItem> listItems() throws Exception {
    return read().items();
  }

  @Override
  public IngestResult read() throws Exception {
    List<ChargeItem> items = new ArrayList<>();
    List<IngestResult.IngestFailure> failures = new ArrayList<>();
    List<String> warnings = new ArrayList<>();

    String fileName = file == null ? "（未指定）" : file.getFileName().toString();
    if (file == null || !Files.isRegularFile(file)) {
      failures.add(
          new IngestResult.IngestFailure(
              fileName,
              0,
              ErrorCodes.get("E-READ-001").code(),
              errorPrefix(ErrorCodes.get("E-READ-001").code()) + "官方目录文件不存在：" + file
                  + "。请先运行 scripts/fetch_official_catalog.py 获取目录快照。"));
      return new IngestResult(items, failures, warnings, SourceKind.OFFICIAL_CATALOG);
    }

    try (org.apache.poi.ss.usermodel.Workbook workbook =
        org.apache.poi.ss.usermodel.WorkbookFactory.create(file.toFile())) {
      if (workbook.getNumberOfSheets() == 0) {
        failures.add(
            new IngestResult.IngestFailure(
                fileName,
                0,
                ErrorCodes.get("E-READ-001").code(),
                errorPrefix(ErrorCodes.get("E-READ-001").code()) + "官方目录工作簿没有工作表。"));
        return new IngestResult(items, failures, warnings, SourceKind.OFFICIAL_CATALOG);
      }
      org.apache.poi.ss.usermodel.Sheet sheet = workbook.getSheetAt(0);
      List<String> headerTexts = readHeaderTexts(sheet);

      List<String> missingSix = new ArrayList<>();
      for (String required : SIX_COLUMNS) {
        if (!headerTexts.contains(required)) {
          missingSix.add(required);
        }
      }
      if (!missingSix.isEmpty()) {
        failures.add(
            new IngestResult.IngestFailure(
                fileName,
                0,
                ErrorCodes.get("E-READ-002").code(),
                errorPrefix(ErrorCodes.get("E-READ-002").code())
                    + "官方目录缺少六列口径字段：" + missingSix + "，已见列名：" + headerTexts
                    + "；该批次不进入口径对照。"));
      }

      boolean hasMappingColumn =
          headerTexts.stream()
              .anyMatch(text -> MAPPING_COLUMN_NAMES.contains(text.trim()));
      if (!hasMappingColumn) {
        failures.add(
            new IngestResult.IngestFailure(
                fileName,
                0,
                ErrorCodes.get("E-CATALOG-MAP").code(),
                errorPrefix(ErrorCodes.get("E-CATALOG-MAP").code())
                    + "未找到国家码↔院内码映射列，已见列名：" + headerTexts
                    + "；本批目录标 scope_conflict，不进入口径对照。"));
        warnings.add("scope_conflict：官方目录映射列缺失，国家码↔院内码口径冲突（E-CATALOG-MAP）。");
      }

      ReadResult result;
      try {
        result = new PriceTableReader().readSheet(sheet, fileName, SourceKind.OFFICIAL_CATALOG);
      } catch (IllegalArgumentException e) {
        failures.add(
            new IngestResult.IngestFailure(
                fileName,
                0,
                ErrorCodes.get("E-READ-002").code(),
                errorPrefix(ErrorCodes.get("E-READ-002").code()) + e.getMessage()
                    + "；该批次不进入口径对照。"));
        return new IngestResult(items, failures, warnings, SourceKind.OFFICIAL_CATALOG);
      }
      for (ReadResult.Failure failure : result.failures()) {
        String code =
            "MISSING_CODE".equals(failure.errorCode()) || "MISSING_NAME".equals(failure.errorCode())
                ? ErrorCodes.get("E-READ-002").code()
                : ErrorCodes.get("E-READ-001").code();
        failures.add(
            new IngestResult.IngestFailure(
                fileName,
                failure.rowNumber(),
                code,
                errorPrefix(code) + failure.message()));
      }
      for (String warning : result.warnings()) {
        warnings.add(fileName + "：" + warning);
      }

      int versionConflictCount = 0;
      int invalidOfficialCodeCount = 0;
      for (ChargeItem item : result.items()) {
        int row = item.source().sourceRow();
        String version = item.source().sourceVersion();
        if (version != null && !version.isEmpty() && !version.equals(expectedVersion)) {
          versionConflictCount++;
          failures.add(
              new IngestResult.IngestFailure(
                  fileName,
                  row,
                  ErrorCodes.get("E-CATALOG-SCOPE").code(),
                  errorPrefix(ErrorCodes.get("E-CATALOG-SCOPE").code())
                      + "第 " + row + " 行（code=" + item.code() + "）目录版本为「" + version
                      + "」，与目标口径「" + expectedVersion + "」冲突，标 scope_conflict，未计入本批。"));
          continue;
        }
        if (item.officialCode() != null && !item.officialCode().matches(OFFICIAL_CODE_PATTERN)) {
          invalidOfficialCodeCount++;
          warnings.add(
              "第 " + row + " 行（code=" + item.code() + "）国家编码「" + item.officialCode()
                  + "」不是 9 位数字，已忽略该官方码。");
          items.add(copyWithoutOfficialCode(item));
        } else {
          items.add(item);
        }
      }
      if (versionConflictCount > 0) {
        warnings.add("官方目录口径版本冲突 " + versionConflictCount + " 行，已进失败清单（E-CATALOG-SCOPE）。");
      }
      if (invalidOfficialCodeCount > 0) {
        warnings.add("非 9 位国家编码 " + invalidOfficialCodeCount + " 条，已忽略官方码。");
      }
    } catch (IOException | RuntimeException e) {
      failures.add(
          new IngestResult.IngestFailure(
              fileName,
              0,
              ErrorCodes.get("E-READ-001").code(),
              errorPrefix(ErrorCodes.get("E-READ-001").code()) + "官方目录 xlsx 不可读："
                  + e.getMessage()));
    }
    return new IngestResult(items, failures, warnings, SourceKind.OFFICIAL_CATALOG);
  }

  /** 前 3 行里命中列名最多的一行，作为字段清单（多表头场景）。 */
  private static List<String> readHeaderTexts(org.apache.poi.ss.usermodel.Sheet sheet) {
    int limit = Math.min(3, sheet.getLastRowNum() + 1);
    org.apache.poi.ss.usermodel.Row best = null;
    int bestScore = -1;
    for (int i = 0; i < limit; i++) {
      org.apache.poi.ss.usermodel.Row row = sheet.getRow(i);
      if (row == null) {
        continue;
      }
      int score = 0;
      for (org.apache.poi.ss.usermodel.Cell cell : row) {
        String text = stringOf(cell);
        if (!text.isEmpty() && SIX_COLUMNS.contains(text.trim())) {
          score++;
        }
      }
      if (score > bestScore) {
        bestScore = score;
        best = row;
      }
    }
    List<String> result = new ArrayList<>();
    if (best == null) {
      return result;
    }
    for (org.apache.poi.ss.usermodel.Cell cell : best) {
      String text = stringOf(cell);
      if (!text.isEmpty()) {
        result.add(text.trim());
      }
    }
    return result;
  }

  private static String stringOf(org.apache.poi.ss.usermodel.Cell cell) {
    if (cell == null) {
      return "";
    }
    try {
      switch (cell.getCellType()) {
        case STRING:
          return cell.getStringCellValue().trim();
        case NUMERIC:
          return String.valueOf((long) cell.getNumericCellValue());
        default:
          return "";
      }
    } catch (RuntimeException e) {
      return "";
    }
  }

  private static ChargeItem copyWithoutOfficialCode(ChargeItem item) {
    return ChargeItem.builder()
        .code(item.code())
        .name(item.name())
        .rawName(item.rawName())
        .aliases(item.aliases())
        .parentCode(item.parentCode())
        .categoryCode(item.categoryCode())
        .officialCode(null)
        .content(item.content())
        .status(item.status())
        .price(item.price())
        .source(item.source())
        .build();
  }

  private static String errorPrefix(String code) {
    return "【" + code + "】" + ErrorCodes.message(code) + "：";
  }

  /** 供脚本核对：六列字段清单一致。 */
  public static boolean coversSixColumns(List<String> header) {
    return header.containsAll(SIX_COLUMNS);
  }
}
