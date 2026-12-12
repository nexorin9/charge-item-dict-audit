package com.chaosforge.dictaudit.command;

import com.chaosforge.dictaudit.web.LocalWebServer;
import java.io.PrintStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.HelpFormatter;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;

/** {@code serve} 命令：启动 127.0.0.1 本地工作台，供桌面壳开窗渲染。 */
public final class ServeCommand implements Command {

  public static final String NAME = "serve";

  private final PrintStream out;

  public ServeCommand() {
    this(System.out);
  }

  public ServeCommand(PrintStream out) {
    this.out = out;
  }

  @Override
  public String getName() {
    return NAME;
  }

  @Override
  public String getDescription() {
    return "启动本地工作台服务（仅监听 127.0.0.1）";
  }

  @Override
  public String getUsage() {
    return "serve [--port <端口>] [--work-dir <目录>] [--once]";
  }

  @Override
  public Options getOptions() {
    Options options = new Options();
    options.addOption(Option.builder("p").longOpt("port").hasArg().argName("port")
        .desc("监听端口，默认 8765").build());
    options.addOption(Option.builder("w").longOpt("work-dir").hasArg().argName("path")
        .desc("工作目录（读取 out/ 产物），默认当前目录").build());
    options.addOption(Option.builder("h").longOpt("help").desc("打印用法").build());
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
      new HelpFormatter().printHelp(getUsage(), options);
      throw new IllegalArgumentException("参数解析失败：" + e.getMessage(), e);
    }
    if (cli.hasOption("help")) {
      new HelpFormatter().printHelp(getUsage(), options);
      return inputState == null ? new CommandState() : inputState;
    }

    int port = Integer.parseInt(cli.getOptionValue("port", "8765"));
    Path workDir = Paths.get(cli.getOptionValue("work-dir", ".")).toAbsolutePath().normalize();
    LocalWebServer server = new LocalWebServer(port, workDir);
    server.start();
    out.println("本地工作台已启动：" + server.baseUrl());
    out.println("工作目录：" + workDir);

    CommandState state = inputState == null ? new CommandState() : inputState;
    state.put("server", server);
    return state;
  }
}
