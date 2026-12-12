package com.chaosforge.dictaudit.rules;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 规则集：从 rule-set-v1.yaml 读版本号与 R1–R7 的算子/依据（任务 5/25/30）。
 *
 * <p>用轻量行解析读内嵌的 YAML 子集（任务书落的是结构化字段，不是任意 YAML），
 * 避免引入 YAML 依赖；字段缺失即静态校验失败，不静默兜底。
 */
public final class RuleSet {

  private final String version;
  private final Map<String, RuleDefinition> rules;
  private final List<String> staticErrors;

  private RuleSet(String version, Map<String, RuleDefinition> rules, List<String> staticErrors) {
    this.version = version;
    this.rules = Collections.unmodifiableMap(new LinkedHashMap<>(rules));
    this.staticErrors = Collections.unmodifiableList(new ArrayList<>(staticErrors));
  }

  public String version() { return version; }
  public Map<String, RuleDefinition> rules() { return rules; }
  public List<String> staticErrors() { return staticErrors; }
  public RuleDefinition get(String id) { return rules.get(id); }

  /** 载入内置默认规则集（版本 v1，依据条款见 spec.md §3）。 */
  public static RuleSet builtin() {
    return fromDefinitions(Builtin.DEFINITIONS, "v1");
  }

  /** 从 yaml 文件载入。 */
  public static RuleSet load(Path yaml) throws IOException {
    String text = Files.readString(yaml, StandardCharsets.UTF_8);
    String version = extract(text, "version", "v1");
    List<RuleDefinition> definitions = new ArrayList<>();
    Matcher block = Pattern.compile("(?m)^  (R[1-7]):\\s*$").matcher(text);
    List<String> ids = new ArrayList<>();
    List<Integer> starts = new ArrayList<>();
    while (block.find()) { ids.add(block.group(1)); starts.add(block.end()); }
    for (int i = 0; i < ids.size(); i++) {
      int end = i + 1 < starts.size() ? text.indexOf("  R", starts.get(i) + 1) : text.length();
      if (end < 0) end = text.length();
      String body = text.substring(starts.get(i), end);
      definitions.add(new RuleDefinition(
          ids.get(i),
          extract(body, "operator", ""),
          extract(body, "basis_file", ""),
          extract(body, "document", ""),
          extract(body, "clause", ""),
          unquote(extract(body, "basis_text", "")),
          Boolean.parseBoolean(extract(body, "empirical", "false").trim()),
          version));
    }
    return fromDefinitions(definitions, version);
  }

  private static RuleSet fromDefinitions(List<RuleDefinition> definitions, String version) {
    Map<String, RuleDefinition> map = new LinkedHashMap<>();
    List<String> errors = new ArrayList<>();
    for (RuleDefinition definition : definitions) {
      map.put(definition.id(), definition);
      if (!definition.hasBasis()) {
        errors.add(definition.id() + " 依据缺失（" + definition.basisRef() + "）");
      }
      if (definition.operator().isEmpty() && !definition.empirical()) {
        errors.add(definition.id() + " 判定算子缺失");
      }
    }
    return new RuleSet(version, map, errors);
  }

  private static String extract(String text, String key, String fallback) {
    Pattern pattern = Pattern.compile("(?m)^\\s*" + Pattern.quote(key) + "\\s*:\\s*(.*)$");
    Matcher matcher = pattern.matcher(text);
    return matcher.find() ? matcher.group(1).trim() : fallback;
  }

  private static String unquote(String value) {
    String v = value.trim();
    if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
      return v.substring(1, v.length() - 1).replace("\\n", "\n").replace("\\\"", "\"");
    }
    return v;
  }

  /** 内置 R1–R7 定义（依据条款原文见 domain 语料）。 */
  static final class Builtin {
    private static final String REG = "《医疗保障基金使用监督管理条例》（国务院令第735号）第三十八条第（三）项";
    private static final String NEG = "domain/rules/医保违规负面清单.md §3.3";
    private static final String SETTLE = "domain/dictionaries/医保结算清单字段规范.md";
    private static final String DUPLICATE_TEXT = "（三）重复收费、超标准收费、分解项目收费；重复收费：已收取某诊疗项目费用，再单独收取该项目内涵或步骤已包含的相关项目费用。";
    private static final String DANGLING_TEXT = "有则必填，无则空项；父级项目应存在且处于启用状态。";
    private static final String CATEGORY_TEXT = "医疗收费信息按 14 类费用分列：床位/诊察/检查/化验/治疗/手术/护理/卫生材料/西药/中药饮片/中成药/一般诊疗/挂号/其他。";

    static final List<RuleDefinition> DEFINITIONS = List.of(
        new RuleDefinition("R1", "groupBy(code).count>1", NEG, REG, "第三十八条第（三）项/§3.3", DUPLICATE_TEXT, false, "v1"),
        new RuleDefinition("R2", "tarjanSCC.cyclePath", NEG, REG, "第三十八条第（三）项", DUPLICATE_TEXT, false, "v1"),
        new RuleDefinition("R3", "parent.status=disabled OR parent.missing", SETTLE, "医保结算清单字段规范", "§3.3", DANGLING_TEXT, false, "v1"),
        new RuleDefinition("R4", "category != officialCodePrefix", SETTLE, "医保结算清单字段规范", "§1 医疗收费信息98项", CATEGORY_TEXT, false, "v1"),
        new RuleDefinition("R5", "model.judge(duplicate|contained|unrelated|unknown)", NEG, REG, "第三十八条第（三）项", DUPLICATE_TEXT, false, "v1"),
        new RuleDefinition("R6", "derivedFrom(contained) + 含/包括/不含", NEG, REG, "第三十八条第（三）项", DUPLICATE_TEXT, false, "v1"),
        new RuleDefinition("R7", "count(parent_code)>1", "", "（经验推断）院内口径未见官方文件", "待确认", "一条项目挂多个上级，需人工确认", true, "v1")
    );
  }
}
