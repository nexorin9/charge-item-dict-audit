package com.chaosforge.dictaudit.submit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 出站写回十种答复的单一分流表（任务 47）。
 *
 * <p>错误族决定处置：认证类停止本批；冲突类复用回执；校验类进死信；限流类退避重试；
 * 其余进死信（可从死信队列手动重放）。这里同时提供 Markdown 渲染，报告文件与本表
 * 同源，避免「文档写一套、代码跑一套」。
 */
public final class SubmitErrorMatrix {

  private SubmitErrorMatrix() {}

  /** 错误族：决定批次如何继续。 */
  public enum Family {
    /** 认证/权限：停止本批，提示检查凭据。 */
    AUTH,
    /** 幂等冲突：复用原回执号，不产生第二张单。 */
    CONFLICT,
    /** 字段校验：该条进死信并给出可读原因。 */
    VALIDATION,
    /** 限流：退避重试，耗尽后进死信。 */
    RATE_LIMIT,
    /** 其余（404/5xx/超时/连接失败/响应不可解析）：进死信，可重放。 */
    OTHER
  }

  /** 一条答复的处置定义。 */
  public static final class Outcome {
    private final String answer;
    private final String code;
    private final String message;
    private final String action;
    private final Family family;

    public Outcome(String answer, String code, String message, String action, Family family) {
      this.answer = answer;
      this.code = code;
      this.message = message;
      this.action = action;
      this.family = family;
    }

    public String answer() { return answer; }
    public String code() { return code; }
    public String message() { return message; }
    public String action() { return action; }
    public Family family() { return family; }
    public boolean stopBatch() { return family == Family.AUTH; }
    public boolean reuseReceipt() { return family == Family.CONFLICT; }
    public boolean deadLetter() { return family == Family.VALIDATION || family == Family.OTHER; }
    public boolean backoffRetry() { return family == Family.RATE_LIMIT; }
  }

  private static final List<Outcome> OUTCOMES = new ArrayList<>();
  private static final Map<String, Outcome> BY_CODE = new LinkedHashMap<>();
  private static final Map<Integer, Outcome> BY_STATUS = new LinkedHashMap<>();

  private static void register(String answer, String code, String message, String action,
                               Family family, Integer status) {
    Outcome outcome = new Outcome(answer, code, message, action, family);
    OUTCOMES.add(outcome);
    BY_CODE.putIfAbsent(code, outcome);
    if (status != null) {
      BY_STATUS.put(status, outcome);
    }
  }

  static {
    // 认证类：401/403 同码 E-AUTH-401，停止本批，不推进任何条目状态
    register("HTTP 401", "E-AUTH-401", "认证失败（401）：Bearer 凭据无效或已过期",
        "停止本批提交，提示检查环境变量 HIS_DICT_TOKEN 后重试", Family.AUTH, 401);
    register("HTTP 403", "E-AUTH-401", "权限不足（403）：当前凭据无字典调整单写回权限",
        "停止本批提交，联系信息科开通写回权限后重试", Family.AUTH, 403);
    // 其余十种答复
    register("HTTP 404", "E-SUBMIT-404", "出站路径不存在（404）：调整单接口地址不可达",
        "该条进死信，核对 HIS_CHANGE_PATH 后重放", Family.OTHER, 404);
    register("HTTP 409", "E-SUBMIT-409", "幂等重复（409）：该调整单已受理",
        "复用原回执号，不产生第二张单，本地状态置为已提交", Family.CONFLICT, 409);
    register("HTTP 422", "E-SUBMIT-422", "字段校验失败（422）：HIS 侧拒绝该调整单",
        "该条进死信并给出可读原因，修正字段后重放", Family.VALIDATION, 422);
    register("HTTP 429", "E-SUBMIT-429", "限流（429）：HIS 侧请求过于频繁",
        "退避重试，耗尽后进死信", Family.RATE_LIMIT, 429);
    register("HTTP 5xx", "E-SUBMIT-500", "服务端错误（5xx）：HIS 字典维护接口暂时不可用",
        "该条进死信并可重放", Family.OTHER, 500);
    register("连接/读取超时", "E-NET-TIMEOUT", "连接或读取超时",
        "该条进死信，检查端点可达性与超时配置后重放", Family.OTHER, null);
    register("连接失败", "E-SUBMIT-CONN", "连接失败：端点不可达或网络被阻断",
        "该条进死信，核对 HIS_DICT_BASE_URL 与内网连通性后重放", Family.OTHER, null);
    register("响应体不可解析", "E-SUBMIT-PARSE", "响应体不可解析或缺回执字段",
        "该条进死信，按 §2 响应字段规范核对后重放", Family.OTHER, null);
    // 兜底：非 2xx 且未枚举的状态码，不静默吞掉
    register("其他非 2xx", "E-SUBMIT-OTHER", "出站返回未预期的状态码",
        "该条进死信，按响应原文定位后重放", Family.OTHER, null);
  }

  /** @return 十种答复定义（只读，顺序即报告顺序） */
  public static List<Outcome> all() {
    return Collections.unmodifiableList(OUTCOMES);
  }

  /** @return HTTP 状态码对应的处置；5xx 统一归入 E-SUBMIT-500 */
  public static Outcome forStatus(int status) {
    if (status >= 500 && status <= 599) {
      return BY_STATUS.get(500);
    }
    Outcome exact = BY_STATUS.get(status);
    if (exact != null) {
      return exact;
    }
    return BY_CODE.get("E-SUBMIT-OTHER");
  }

  /** 超时专用分流（与连接失败区分）。 */
  public static Outcome timeout() {
    return BY_CODE.get("E-NET-TIMEOUT");
  }

  /** 连接失败专用分流。 */
  public static Outcome connectionFailed() {
    return BY_CODE.get("E-SUBMIT-CONN");
  }

  /** 响应不可解析或缺字段专用分流。 */
  public static Outcome unparsable() {
    return BY_CODE.get("E-SUBMIT-PARSE");
  }

  /** @param code 已有错误码（来自出站异常或提交闸门） */
  public static Outcome forCode(String code) {
    Outcome outcome = BY_CODE.get(code);
    if (outcome == null) {
      throw new IllegalArgumentException("未登记的出站错误码：" + code + "（不猜测处置动作）");
    }
    return outcome;
  }

  /** @return 可直接落盘的 Markdown 报告 */
  public static String renderMarkdown() {
    StringBuilder sb = new StringBuilder();
    sb.append("# 写回失败与降级矩阵\n\n");
    sb.append("> 十种 HIS 侧答复各有明确动作。错误族决定批次如何继续：")
      .append("认证类停止本批、冲突类复用回执、校验类进死信、限流类退避重试、其余进死信。\n\n");
    sb.append("| 答复 | 错误码 | 中文文案 | 处置动作 | 错误族 |\n");
    sb.append("|---|---|---|---|---|\n");
    for (Outcome outcome : OUTCOMES) {
      sb.append("| ").append(outcome.answer()).append(" | ").append(outcome.code())
        .append(" | ").append(outcome.message()).append(" | ").append(outcome.action())
        .append(" | ").append(outcome.family()).append(" |\n");
    }
    sb.append("\n## 不推进状态的约定\n\n");
    sb.append("- 认证类（401/403）停止本批提交，未提交的条目保持原阶段，不做本地状态推进。\n");
    sb.append("- 409 一律复用原回执号；重试与断点续跑都不得产生第二张单。\n");
    sb.append("- 死信条目保留原始请求体、错误码、重试次数与最后错误时间，重放复用原幂等键。\n");
    return sb.toString();
  }

  /** 把矩阵报告写到指定路径（reports/submit-error-matrix.md）。 */
  public static void writeReport(Path path) throws IOException {
    Path parent = path.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    Files.writeString(path, renderMarkdown(), StandardCharsets.UTF_8);
  }
}
