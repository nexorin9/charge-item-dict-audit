package com.chaosforge.dictaudit.command;

import com.chaosforge.dictaudit.config.AppConfig;
import com.chaosforge.dictaudit.persist.AuditChain;
import com.chaosforge.dictaudit.persist.StateStore;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;

/** {@code verify} 命令：重算审计链哈希，检出任何事后改动。 */
public final class VerifyCommand implements Command {

  public static final String NAME = "verify";

  private final PrintStream out;

  public VerifyCommand() {
    this(System.out);
  }

  public VerifyCommand(PrintStream out) {
    this.out = out;
  }

  @Override
  public String getName() {
    return NAME;
  }

  @Override
  public String getDescription() {
    return "校验审计链哈希（只增不改，篡改可检出）";
  }

  @Override
  public String getUsage() {
    return "verify [--db <状态库路径>] [--batch <批次号>]";
  }

  @Override
  public Options getOptions() {
    Options options = new Options();
    options.addOption(Option.builder("d").longOpt("db").hasArg().argName("path")
        .desc("状态库路径，默认取 STATE_DB 或 data/state.db").build());
    options.addOption(Option.builder("b").longOpt("batch").hasArg().argName("id")
        .desc("只校验指定批次的审计条目").build());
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
    CommandLine cli = new DefaultParser().parse(getOptions(), args);
    String dbPath = cli.getOptionValue("db", AppConfig.get().stateDb().toString());
    Path db = Path.of(dbPath);
    if (!Files.exists(db)) {
      out.println("状态库不存在：" + db + "（尚无审计链，校验跳过）");
      CommandState state = inputState == null ? new CommandState() : inputState;
      state.put("auditVerify", "skipped");
      return state;
    }
    try (StateStore store = new StateStore(db); AuditChain chain = new AuditChain(store)) {
      AuditChain.Verification result = chain.verify();
      if (result.ok()) {
        out.println("审计链校验通过：条目哈希连续，链尾一致");
      } else {
        out.println("审计链校验失败（E-AUDIT-TAMPER）：被改动的序号 " + result.tamperedSeqs());
        throw new IllegalStateException(result.message());
      }
      String batch = cli.getOptionValue("batch");
      if (batch != null) {
        out.println("批次 " + batch + " 审计条目数：" + chain.queryByBatch(batch).size());
      }
      CommandState state = inputState == null ? new CommandState() : inputState;
      state.put("auditVerify", result.ok() ? "ok" : "tampered");
      return state;
    }
  }
}
