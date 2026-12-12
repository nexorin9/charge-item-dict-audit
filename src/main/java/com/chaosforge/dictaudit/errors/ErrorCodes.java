package com.chaosforge.dictaudit.errors;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 错误码单一真源（任务 51）。
 *
 * <p>每个错误码 → 中文文案 → 处置动作，供界面、日志、写回错误矩阵共用同一份定义，
 * 避免同一错误在三个地方写出三种说法。
 */
public final class ErrorCodes {

  private ErrorCodes() {}

  /** 一条错误码定义。 */
  public static final class Definition {
    private final String code;
    private final String message;
    private final String action;

    public Definition(String code, String message, String action) {
      this.code = code;
      this.message = message;
      this.action = action;
    }

    public String code() {
      return code;
    }

    public String message() {
      return message;
    }

    public String action() {
      return action;
    }
  }

  private static final Map<String, Definition> REGISTRY = new LinkedHashMap<>();

  private static void register(String code, String message, String action) {
    REGISTRY.put(code, new Definition(code, message, action));
  }

  static {
    // 取数
    register("E-READ-001", "文件不可读或编码无法识别", "改用文件投递路径并核对源文件编码");
    register("E-READ-002", "缺必需列", "补齐必需列后重新投递该批次");
    register("E-READ-003", "合并单元格回填失败", "核对源文件合并区域");
    register("E-AUTH-401", "认证失败（401/403）", "检查凭据位 HIS_DICT_TOKEN 后重试");
    register("E-NET-TIMEOUT", "连接或读取超时", "检查端点可达性，重试次数由配置决定");
    register("E-DB-PERM", "只读账号无 SELECT 权限", "联系信息科开通视图只读权限");
    register("E-DB-VIEW", "视图不存在", "核对 v_his_charge_item_dict 是否已改名");
    register("E-DB-COL", "视图列改名", "按提示把列改回 parent_code 或改用文件投递");
    register("E-CATALOG-SCOPE", "官方目录口径版本冲突", "按目标统筹区执行口径核对");
    register("E-CATALOG-MAP", "国家码↔院内码映射列缺失", "补映射列后再跑口径对照");
    // 规则与判定
    register("E-RULE-BASIS", "规则依据缺失", "补全依据条款后再发新版规则集");
    register("E-NO-BASIS", "结论无最小依据集合", "补齐两条原文行与依据条款，否则不进候选表");
    register("E-AMBIGUOUS", "跨源匹配不唯一", "标 ambiguous 交人工裁定，不自动判定");
    // 模型
    register("E-MODEL-CONFIG", "模型配置缺失", "补齐 MODEL_BASE_URL / MODEL_NAME 环境变量");
    register("E-MODEL-SCHEMA", "模型响应 schema 不合格", "重试 1 次后仍不合格判 unknown");
    register("E-MODEL-UNREACH", "模型端点不可达", "确定性结论照出，语义结论判 unknown 进人工队列");
    // 写回
    register("E-SUBMIT-UNCONFIRMED", "存在未勾选结论，提交被拒", "人工勾选后再提交");
    register("E-SUBMIT-422", "字段校验失败（422）", "该条进死信并给出可读原因");
    register("E-SUBMIT-409", "幂等重复（409）", "复用原回执号，不产生第二张单");
    register("E-SUBMIT-429", "限流（429）", "退避重试，耗尽后进死信");
    register("E-SUBMIT-500", "服务端错误（5xx）", "进死信并可重放");
    register("E-SUBMIT-STATE", "非法状态跳转", "只到 pending_review，不得本地改成生效");
    // 审计与存储
    register("E-AUDIT-TAMPER", "审计链哈希不一致", "列出被改动的序号并停止信任该链");
    register("E-DB-SCHEMA", "状态库 schema 版本不兼容", "执行向前迁移脚本");
  }

  /** @return 全部定义的只读快照（按注册顺序） */
  public static Map<String, Definition> all() {
    return new LinkedHashMap<>(REGISTRY);
  }

  /** @return 指定错误码的定义，不存在时返回 null（不静默兜底） */
  public static Definition get(String code) {
    return REGISTRY.get(code);
  }

  /** @return 错误码对应的中文文案，未登记时返回原码 */
  public static String message(String code) {
    Definition definition = REGISTRY.get(code);
    return definition == null ? code : definition.message();
  }
}
