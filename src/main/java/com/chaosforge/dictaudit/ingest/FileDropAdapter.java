package com.chaosforge.dictaudit.ingest;

import com.chaosforge.dictaudit.config.AppConfig;
import com.chaosforge.dictaudit.errors.ErrorCodes;
import com.chaosforge.dictaudit.io.NameNormalizer;
import com.chaosforge.dictaudit.io.PriceTableReader;
import com.chaosforge.dictaudit.io.ReadResult;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 取数形态三：文件投递（{@code dict-inbox/*.xlsx} 与 {@code *.csv}）。
 *
 * <p>xlsx 复用 {@link PriceTableReader}（多表头探测、合并单元格回填、脏行计数都已在那里实现，
 * 本类不改它的既有行为）；csv 自己实现：UTF-8 严格解码优先，失败后 GB18030 重试一次，
 * 仍失败就把整文件标 unreadable（E-READ-001），绝不猜测内容。
 *
 * <p>缺必需列「项目编码」→ E-READ-002 并列出已见列名；脏行进失败清单并带物理行号，不静默丢。
 */
public final class FileDropAdapter implements ChargeItemSource {

  private static final int HEADER_PROBE_ROWS = 3;
  private final Path directory;

  /** 从配置构造：投递目录来自 {@code DICT_INBOX}。 */
  public FileDropAdapter() {
    this(AppConfig.get().dictInbox());
  }

  /** 可注入目录的构造重载：测试里指向临时目录。 */
  public FileDropAdapter(Path directory) {
    this.directory = directory;
  }

  @Override
  public String name() {
    return "文件投递";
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

    if (directory == null || !Files.isDirectory(directory)) {
      failures.add(
          new IngestResult.IngestFailure(
              String.valueOf(directory),
              0,
              ErrorCodes.get("E-READ-001").code(),
              "文件投递目录不存在或不是目录：" + directory + "。"
                  + ErrorCodes.get("E-READ-001").action()));
      return new IngestResult(items, failures, warnings, SourceKind.FILE_DROP);
    }

    List<Path> files;
    try (java.util.stream.Stream<Path> stream = Files.list(directory)) {
      files =
          stream
              .filter(Files::isRegularFile)
              .filter(path -> !path.getFileName().toString().startsWith("~$"))
              .filter(
                  path -> {
                    String name = path.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                    return name.endsWith(".xlsx") || name.endsWith(".csv");
                  })
              .sorted(Comparator.comparing(path -> path.getFileName().toString()))
              .toList();
    } catch (IOException e) {
      failures.add(
          new IngestResult.IngestFailure(
              directory.toString(),
              0,
              ErrorCodes.get("E-READ-001").code(),
              "文件投递目录不可读：" + e.getMessage() + "。" + ErrorCodes.get("E-READ-001").action()));
      return new IngestResult(items, failures, warnings, SourceKind.FILE_DROP);
    }

    if (files.isEmpty()) {
      warnings.add("文件投递目录 " + directory + " 下没有 .xlsx / .csv 文件。");
    }

    for (Path file : files) {
      String fileName = file.getFileName().toString();
      int before = items.size();
      if (fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".csv")) {
        readCsv(file, fileName, items, failures, warnings);
      } else {
        readXlsx(file, fileName, items, failures, warnings);
      }
      warnings.add("文件 " + fileName + " 解析出 " + (items.size() - before) + " 条。");
    }
    return new IngestResult(items, failures, warnings, SourceKind.FILE_DROP);
  }

  private void readXlsx(
      Path file,
      String fileName,
      List<ChargeItem> items,
      List<IngestResult.IngestFailure> failures,
      List<String> warnings) {
    try {
      ReadResult result = new PriceTableReader().read(file.toFile());
      items.addAll(result.items());
      for (ReadResult.Failure failure : result.failures()) {
        String code =
            "MISSING_CODE".equals(failure.errorCode()) || "MISSING_NAME".equals(failure.errorCode())
                ? ErrorCodes.get("E-READ-002").code()
                : ErrorCodes.get("E-READ-001").code();
        failures.add(
            new IngestResult.IngestFailure(
                fileName, failure.rowNumber(), code, errorPrefix(code) + failure.message()));
      }
      for (String warning : result.warnings()) {
        warnings.add(fileName + "：" + warning);
      }
    } catch (IllegalArgumentException e) {
      // PriceTableReader 在前 3 行找不到「项目编码 + 项目名称」时会抛错，消息里已列出已见列名
      failures.add(
          new IngestResult.IngestFailure(
              fileName,
              0,
              ErrorCodes.get("E-READ-002").code(),
              errorPrefix(ErrorCodes.get("E-READ-002").code()) + e.getMessage()
                  + "（该批次不进入判定）"));
    } catch (IOException | RuntimeException e) {
      failures.add(
          new IngestResult.IngestFailure(
              fileName,
              0,
              ErrorCodes.get("E-READ-001").code(),
              errorPrefix(ErrorCodes.get("E-READ-001").code()) + "xlsx 文件不可读："
                  + e.getMessage()));
    }
  }

  private void readCsv(
      Path file,
      String fileName,
      List<ChargeItem> items,
      List<IngestResult.IngestFailure> failures,
      List<String> warnings) {
    byte[] bytes;
    try {
      bytes = Files.readAllBytes(file);
    } catch (IOException e) {
      failures.add(
          new IngestResult.IngestFailure(
              fileName,
              0,
              ErrorCodes.get("E-READ-001").code(),
              errorPrefix(ErrorCodes.get("E-READ-001").code()) + "csv 文件不可读："
                  + e.getMessage()));
      return;
    }

    String text = decodeUtf8ThenGb18030(bytes);
    if (text == null) {
      failures.add(
          new IngestResult.IngestFailure(
              fileName,
              0,
              ErrorCodes.get("E-READ-001").code(),
              errorPrefix(ErrorCodes.get("E-READ-001").code())
                  + "csv 文件按 UTF-8 解码失败，改用 GB18030 重试一次仍失败，已标 unreadable，不猜测内容。"));
      return;
    }
    if (text.startsWith("\uFEFF")) {
      text = text.substring(1);
    }

    List<CsvRow> rows = parseCsv(text);
    if (rows.isEmpty()) {
      failures.add(
          new IngestResult.IngestFailure(
              fileName,
              0,
              ErrorCodes.get("E-READ-001").code(),
              errorPrefix(ErrorCodes.get("E-READ-001").code()) + "csv 文件为空，无可取数内容。"));
      return;
    }

    Map<String, String> aliases = PriceTableReader.columnAliases();
    CsvRow header = null;
    int bestScore = -1;
    int probeLimit = Math.min(HEADER_PROBE_ROWS, rows.size());
    for (int i = 0; i < probeLimit; i++) {
      CsvRow candidate = rows.get(i);
      Map<String, Integer> mapping = mapHeader(candidate.fields, aliases);
      int score = mapping.size();
      if (score > bestScore) {
        bestScore = score;
        header = candidate;
      }
    }
    Map<String, Integer> columns =
        header == null ? Map.of() : mapHeader(header.fields, aliases);
    if (header == null || !columns.containsKey("code") || !columns.containsKey("name")) {
      List<String> seen = header == null ? List.of() : header.fields;
      failures.add(
          new IngestResult.IngestFailure(
              fileName,
              header == null ? 0 : header.line,
              ErrorCodes.get("E-READ-002").code(),
              errorPrefix(ErrorCodes.get("E-READ-002").code())
                  + "csv 缺必需列「项目编码」或「项目名称」，已见列名：" + seen + "；该批次不进入判定。"));
      return;
    }

    int extraHeaderRows = 0;
    int blankRows = 0;
    String sourceVersion = "";
    int startIndex = rows.indexOf(header) + 1;
    for (int i = startIndex; i < rows.size(); i++) {
      CsvRow row = rows.get(i);
      if (isBlank(row.fields)) {
        blankRows++;
        continue;
      }
      String code = value(row, columns, "code");
      String name = value(row, columns, "name");
      if (isRepeatedHeader(code, name)) {
        extraHeaderRows++;
        continue;
      }
      String version = value(row, columns, "sourceVersion");
      if (!version.isEmpty()) {
        sourceVersion = version;
      }
      if (code.isEmpty()) {
        failures.add(
            new IngestResult.IngestFailure(
                fileName,
                row.line,
                ErrorCodes.get("E-READ-002").code(),
                errorPrefix(ErrorCodes.get("E-READ-002").code())
                    + "第 " + row.line + " 行缺少「项目编码」，已进失败清单，未计入目录。"));
        continue;
      }
      if (name.isEmpty()) {
        failures.add(
            new IngestResult.IngestFailure(
                fileName,
                row.line,
                ErrorCodes.get("E-READ-002").code(),
                errorPrefix(ErrorCodes.get("E-READ-002").code())
                    + "第 " + row.line + " 行（code=" + code + "）缺少「项目名称」，已进失败清单，未计入目录。"));
        continue;
      }
      try {
        items.add(
            ChargeItem.builder()
                .code(code)
                .name(NameNormalizer.normalize(name))
                .rawName(name)
                .aliases(splitAliases(value(row, columns, "aliases")))
                .parentCode(value(row, columns, "parentCode"))
                .categoryCode(value(row, columns, "categoryCode"))
                .officialCode(value(row, columns, "officialCode"))
                .content(value(row, columns, "content"))
                .status(Status.parse(value(row, columns, "status")))
                .price(parsePrice(value(row, columns, "price")))
                .source(new SourceRef(fileName, row.line, sourceVersion, SourceKind.FILE_DROP))
                .build());
      } catch (RuntimeException e) {
        failures.add(
            new IngestResult.IngestFailure(
                fileName,
                row.line,
                ErrorCodes.get("E-READ-001").code(),
                errorPrefix(ErrorCodes.get("E-READ-001").code())
                    + "第 " + row.line + " 行（code=" + code + "）映射为统一条目失败：" + e.getMessage()));
      }
    }
    if (blankRows > 0) {
      warnings.add(fileName + "：跳过空行 " + blankRows + " 行");
    }
    if (extraHeaderRows > 0) {
      warnings.add(fileName + "：跳过重复表头行 " + extraHeaderRows + " 行");
    }
  }

  /** UTF-8 严格解码；失败仅用 GB18030 重试一次；两者都失败返回 null。 */
  private static String decodeUtf8ThenGb18030(byte[] bytes) {
    String utf8 = strictDecode(bytes, StandardCharsets.UTF_8.newDecoder());
    if (utf8 != null) {
      return utf8;
    }
    return strictDecode(bytes, java.nio.charset.Charset.forName("GB18030").newDecoder());
  }

  private static String strictDecode(byte[] bytes, CharsetDecoder decoder) {
    decoder.onMalformedInput(CodingErrorAction.REPORT);
    decoder.onUnmappableCharacter(CodingErrorAction.REPORT);
    try {
      return decoder.decode(ByteBuffer.wrap(bytes)).toString();
    } catch (CharacterCodingException e) {
      return null;
    }
  }

  /** CSV 记录（带物理行号，1 起）。支持引号包裹、双引号转义、引号内换行。 */
  private static final class CsvRow {
    private final int line;
    private final List<String> fields;

    private CsvRow(int line, List<String> fields) {
      this.line = line;
      this.fields = fields;
    }
  }

  private static List<CsvRow> parseCsv(String text) {
    List<CsvRow> rows = new ArrayList<>();
    List<String> current = new ArrayList<>();
    StringBuilder field = new StringBuilder();
    int line = 1;
    int recordStartLine = 1;
    boolean inQuotes = false;
    boolean hasContent = false;

    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (inQuotes) {
        if (ch == '"') {
          if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
            field.append('"');
            i++;
          } else {
            inQuotes = false;
          }
        } else {
          field.append(ch);
          if (ch == '\n') {
            line++;
          }
        }
        continue;
      }
      if (ch == '"' && field.length() == 0) {
        inQuotes = true;
        hasContent = true;
      } else if (ch == ',') {
        current.add(field.toString().trim());
        field.setLength(0);
        hasContent = true;
      } else if (ch == '\n' || ch == '\r') {
        if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
          i++;
        }
        current.add(field.toString().trim());
        field.setLength(0);
        if (hasContent || !current.stream().allMatch(String::isEmpty)) {
          rows.add(new CsvRow(recordStartLine, new ArrayList<>(current)));
        }
        current.clear();
        line++;
        recordStartLine = line;
        hasContent = false;
      } else {
        field.append(ch);
        hasContent = true;
      }
    }
    current.add(field.toString().trim());
    if (!current.stream().allMatch(String::isEmpty)) {
      rows.add(new CsvRow(recordStartLine, current));
    }
    return rows;
  }

  private static Map<String, Integer> mapHeader(List<String> fields, Map<String, String> aliases) {
    Map<String, Integer> mapping = new LinkedHashMap<>();
    for (int i = 0; i < fields.size(); i++) {
      String field = aliases.get(fields.get(i).trim());
      if (field != null) {
        mapping.putIfAbsent(field, i);
      }
    }
    return mapping;
  }

  private static String value(CsvRow row, Map<String, Integer> columns, String field) {
    Integer index = columns.get(field);
    if (index == null || index >= row.fields.size()) {
      return "";
    }
    return row.fields.get(index).trim();
  }

  private static boolean isBlank(List<String> fields) {
    return fields.stream().allMatch(String::isEmpty);
  }

  private static boolean isRepeatedHeader(String code, String name) {
    return Arrays.asList(
            PriceTableReader.COLUMN_CODE, "项目代码", "编码", PriceTableReader.COLUMN_NAME, "收费项目名称", "名称")
        .contains(code)
        || Arrays.asList(
                PriceTableReader.COLUMN_CODE, "项目代码", "编码", PriceTableReader.COLUMN_NAME, "收费项目名称", "名称")
            .contains(name);
  }

  private static List<String> splitAliases(String raw) {
    if (raw.isEmpty()) {
      return List.of();
    }
    List<String> result = new ArrayList<>();
    for (String part : raw.split("[、,，;；/／|]")) {
      if (!part.trim().isEmpty()) {
        result.add(part.trim());
      }
    }
    return result;
  }

  private static BigDecimal parsePrice(String raw) {
    if (raw.isEmpty()) {
      return null;
    }
    try {
      return new BigDecimal(raw);
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private static String errorPrefix(String code) {
    return "【" + code + "】" + ErrorCodes.message(code) + "：";
  }

  /** 供测试核对：当前扫描目录。 */
  public Path directory() {
    return directory;
  }
}
