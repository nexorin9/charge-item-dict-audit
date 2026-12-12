package com.chaosforge.dictaudit.command;

import com.chaosforge.dictaudit.audit.AuditOperation;
import com.chaosforge.dictaudit.audit.AuditReport;
import com.chaosforge.dictaudit.audit.ResultsToTable;
import com.chaosforge.dictaudit.io.CsvWriter;
import com.chaosforge.dictaudit.rules.Finding;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.HelpFormatter;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;

/**
 * {@code audit} 命令：读一份价表，产出《疑似重复项清单》与价表体检表。
 *
 * <p>用法：
 *
 * <pre>
 *   audit --file tests/samples/price_table_sample.xlsx --out out/audit.csv
 * </pre>
 *
 * <p>产物：
 *
 * <ul>
 *   <li>{@code out/audit.csv}——逐条结论，每行带判定、依据条款与目录原文行号
 *   <li>{@code out/metrics.csv}——体检表，固定三列 metric / metric_value / metric_type
 * </ul>
 */
public final class AuditCommand implements Command {

  /** 命令名。 */
  public static final String NAME = "audit";

  /** 结论表列名，顺序固定。 */
  public static final List<String> FINDING_HEADER =
      List.of("code", "name", "verdict", "basis_rule", "basis_clause", "source_file", "source_row");

  private final PrintStream out;
  private final PrintStream err;

  public AuditCommand() {
    this(System.out, System.err);
  }

  public AuditCommand(PrintStream out) {
    this(out, System.err);
  }

  public AuditCommand(PrintStream out, PrintStream err) {
    this.out = out;
    this.err = err;
  }

  @Override
  public String getName() {
    return NAME;
  }

  @Override
  public String getDescription() {
    return "跑一遍价表目录体检，产出疑似重复项清单与体检表";
  }

  @Override
  public String getUsage() {
    return "audit --file <价表文件> [--out <结论表路径>] [--metrics-out <体检表路径>]";
  }

  @Override
  public Options getOptions() {
    Options options = new Options();
    options.addOption(
        Option.builder("f")
            .longOpt("file")
            .hasArg()
            .argName("path")
            .desc("价表文件路径（HIS 导出的 xlsx）")
            .build());
    options.addOption(
        Option.builder("o")
            .longOpt("out")
            .hasArg()
            .argName("path")
            .desc("逐条结论表输出路径，默认 out/audit.csv")
            .build());
    options.addOption(
        Option.builder("m")
            .longOpt("metrics-out")
            .hasArg()
            .argName("path")
            .desc("体检表输出路径，默认与结论表同目录的 metrics.csv")
            .build());
    options.addOption(
        Option.builder("h").longOpt("help").desc("打印本命令用法").build());
    return options;
  }

  @Override
  public void main(String[] args) {
    try {
      execute(null, args);
    } catch (Exception e) {
      throw new IllegalStateException(e.getMessage(), e);
    }
  }

  @Override
  public CommandState execute(CommandState inputState, String[] args) throws Exception {
    Options options = getOptions();
    CommandLine cli;
    try {
      cli = new DefaultParser().parse(options, args);
    } catch (ParseException e) {
      printUsage(options, err);
      throw new IllegalArgumentException("参数解析失败：" + e.getMessage(), e);
    }

    if (cli.hasOption("help")) {
      printUsage(options, out);
      return inputState == null ? new CommandState() : inputState;
    }

    String filePath = cli.getOptionValue("file");
    if (filePath == null || filePath.trim().isEmpty()) {
      printUsage(options, err);
      throw new IllegalArgumentException("缺少必填参数 --file（价表文件路径）");
    }
    File priceTable = new File(filePath);
    if (!priceTable.exists()) {
      throw new IllegalArgumentException("价表文件不存在：" + priceTable.getPath());
    }

    Path findingsOut = Paths.get(cli.getOptionValue("out", "out/audit.csv"));
    Path metricsOut =
        cli.hasOption("metrics-out")
            ? Paths.get(cli.getOptionValue("metrics-out"))
            : resolveSiblingMetricsPath(findingsOut);

    AuditReport report = new AuditOperation().run(priceTable);

    writeFindings(findingsOut, report);
    writeMetrics(metricsOut, report);

    printSummary(report, findingsOut, metricsOut);

    CommandState state = inputState == null ? new CommandState() : inputState;
    state.report(report);
    state.put("findingsOut", findingsOut.toString());
    state.put("metricsOut", metricsOut.toString());
    return state;
  }

  private static Path resolveSiblingMetricsPath(Path findingsOut) {
    Path parent = findingsOut.getParent();
    String fileName = findingsOut.getFileName().toString();
    String base = fileName.contains(".") ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;
    String name = base.equals("audit") ? "metrics.csv" : base + "-metrics.csv";
    return parent == null ? Paths.get(name) : parent.resolve(name);
  }

  private void writeFindings(Path target, AuditReport report) throws Exception {
    List<List<String>> rows = new ArrayList<>();
    for (Finding finding : report.findings()) {
      rows.add(
          List.of(
              finding.code(),
              finding.name(),
              finding.verdict().code(),
              finding.basis().ruleId(),
              finding.basis().basisClause(),
              finding.source().sourceFile(),
              String.valueOf(finding.source().sourceRow())));
    }
    CsvWriter.write(target, FINDING_HEADER, rows);
  }

  private void writeMetrics(Path target, AuditReport report) throws Exception {
    List<List<String>> rows = new ArrayList<>();
    for (ResultsToTable.Row row : ResultsToTable.toRows(report.metrics())) {
      rows.add(List.of(row.metric(), row.metricValue(), row.metricType()));
    }
    CsvWriter.write(target, ResultsToTable.header(), rows);
  }

  private void printSummary(AuditReport report, Path findingsOut, Path metricsOut) {
    out.println("价表目录体检完成");
    out.println("  目录条目：" + report.readResult().items().size() + " 条");
    out.println("  命中结论：" + report.findingCount() + " 条");
    out.println("  结论表：" + findingsOut.toString());
    out.println("  体检表：" + metricsOut.toString());
    for (String warning : report.readResult().warnings()) {
      out.println("  提示：" + warning);
    }
    for (com.chaosforge.dictaudit.io.ReadResult.Failure failure : report.readResult().failures()) {
      out.println("  失败行：" + failure.message());
    }
    List<Finding> findings = report.findings();
    if (!findings.isEmpty()) {
      out.println("  样例（前 3 条）：");
      int shown = 0;
      for (Finding finding : findings) {
        if (shown >= 3) {
          break;
        }
        out.println(
            "    ["
                + finding.verdict().code()
                + "] "
                + finding.code()
                + " "
                + finding.name()
                + " ← "
                + finding.source().sourceFile()
                + ":"
                + finding.source().sourceRow()
                + " 依据 "
                + finding.basis().ruleId());
        shown++;
      }
    }
  }

  private void printUsage(Options options, PrintStream target) {
    HelpFormatter formatter = new HelpFormatter();
    java.io.PrintWriter writer =
        new java.io.PrintWriter(new java.io.OutputStreamWriter(target, StandardCharsets.UTF_8), true);
    formatter.printHelp(writer, 100, getUsage(), getDescription(), options, 2, 2, "");
    writer.flush();
  }
}
