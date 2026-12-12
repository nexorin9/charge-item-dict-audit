package com.chaosforge.dictaudit;

import com.chaosforge.dictaudit.command.AuditCommand;
import com.chaosforge.dictaudit.command.Command;
import com.chaosforge.dictaudit.command.CommandState;
import com.chaosforge.dictaudit.command.ServeCommand;
import com.chaosforge.dictaudit.command.VerifyCommand;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 命令行入口：把参数交给对应的命令。
 *
 * <p>每个产品动作都是一个 {@link Command}，入口只做分发，不含业务逻辑——
 * 同一套 Operation 与同一套入口参数约定，命令之间可串联。
 */
public final class Main {

  private static final Map<String, Command> COMMANDS = new LinkedHashMap<>();

  static {
    AuditCommand audit = new AuditCommand();
    COMMANDS.put(audit.getName(), audit);
    ServeCommand serve = new ServeCommand();
    COMMANDS.put(serve.getName(), serve);
    VerifyCommand verify = new VerifyCommand();
    COMMANDS.put(verify.getName(), verify);
  }

  private Main() {}

  /**
   * @param args 命令行参数
   * @throws Exception 命令执行失败
   */
  public static void main(String[] args) throws Exception {
    if (args.length == 0) {
      printHelp();
      return;
    }
    String name = args[0];
    if ("help".equals(name) || "--help".equals(name) || "-h".equals(name)) {
      printHelp();
      return;
    }
    Command command = COMMANDS.get(name);
    if (command == null) {
      printHelp();
      throw new IllegalArgumentException("未知命令：" + name + "，可用命令：" + String.join("、", COMMANDS.keySet()));
    }
    String[] rest = new String[args.length - 1];
    System.arraycopy(args, 1, rest, 0, rest.length);
    CommandState state = command.execute(null, rest);
    if (state == null) {
      throw new IllegalStateException("命令未返回状态：" + name);
    }
  }

  private static void printHelp() {
    System.out.println("收费项目字典查重系统");
    System.out.println();
    System.out.println("用法：charge-item-dict-audit <命令> [参数]");
    System.out.println();
    System.out.println("可用命令：");
    for (Command command : COMMANDS.values()) {
      System.out.println("  " + command.getName() + " —— " + command.getDescription());
      System.out.println("      " + command.getUsage());
    }
  }
}
