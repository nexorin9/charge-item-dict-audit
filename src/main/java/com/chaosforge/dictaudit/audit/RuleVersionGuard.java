package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.RuleDefinition;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 规则版本守卫：规则集版本 + 结论集合签名（sha256）比对。
 *
 * <p>签名只取 {@code code|ruleId|verdict} 排序后的集合，依据文本仅措辞变化时签名不变；
 * 一旦判定面变了（结论集合不同），守卫失败并列出差异结论 id。边界用例集由
 * {@link BoundaryCases} 加载、{@link AuditRunner} 重跑，不靠人工记忆。
 */
public final class RuleVersionGuard {

  /** 一次守卫结果。 */
  public static final class GuardResult {
    private final boolean passed;
    private final String baselineSignature;
    private final String actualSignature;
    private final List<String> diffIds;
    private final String message;

    GuardResult(boolean passed, String baselineSignature, String actualSignature,
        List<String> diffIds, String message) {
      this.passed = passed;
      this.baselineSignature = baselineSignature;
      this.actualSignature = actualSignature;
      this.diffIds = Collections.unmodifiableList(new ArrayList<>(diffIds));
      this.message = message;
    }

    public boolean passed() { return passed; }
    public String baselineSignature() { return baselineSignature; }
    public String actualSignature() { return actualSignature; }
    public List<String> diffIds() { return diffIds; }
    public String message() { return message; }
  }

  private RuleVersionGuard() {}

  /** @param ruleSet 规则集 @return 版本号 */
  public static String version(RuleSet ruleSet) {
    return ruleSet.version();
  }

  /**
   * @param findings 结论集合
   * @return 排序后的签名条目（code|ruleId|verdict）
   */
  public static List<String> signatureEntries(List<Finding> findings) {
    List<String> entries = new ArrayList<>();
    for (Finding finding : findings) {
      entries.add(finding.code() + "|" + finding.basis().ruleId() + "|"
          + finding.verdict().code());
    }
    Collections.sort(entries);
    return entries;
  }

  /** @param findings 结论集合 @return sha256 签名 */
  public static String signature(List<Finding> findings) {
    String joined = String.join("\n", signatureEntries(findings));
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(joined.getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder();
      for (byte b : hash) {
        sb.append(String.format("%02x", b & 0xff));
      }
      return sb.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("当前 JVM 不支持 SHA-256，无法生成结论签名", e);
    }
  }

  /** @param expected 基线结论 @param actual 当前结论 @return 差异 id（双向差集） */
  public static List<String> diffIds(List<Finding> expected, List<Finding> actual) {
    return diffEntries(signatureEntries(expected), signatureEntries(actual));
  }

  private static List<String> diffEntries(List<String> expected, List<String> actual) {
    Set<String> left = new LinkedHashSet<>(expected);
    Set<String> right = new LinkedHashSet<>(actual);
    Set<String> all = new LinkedHashSet<>();
    all.addAll(left);
    all.addAll(right);
    List<String> diff = new ArrayList<>();
    for (String entry : all) {
      if (!left.contains(entry) || !right.contains(entry)) {
        diff.add(entry);
      }
    }
    return diff;
  }

  /** @param findings 当前结论 @param baselineSignature 基线签名 @return 守卫结果 */
  public static GuardResult verify(List<Finding> findings, String baselineSignature) {
    String actual = signature(findings);
    if (baselineSignature == null || baselineSignature.isEmpty()) {
      return new GuardResult(false, "", actual, signatureEntries(findings),
          "基线签名缺失，禁止发版");
    }
    // 重跑集合的签名相同即通过；签名不同给出差异 id（以签名为准，不要求持有基线对象）。
    if (baselineSignature.equals(actual)) {
      return new GuardResult(true, baselineSignature, actual, Collections.emptyList(),
          "结论集合与基线一致，允许发版");
    }
    // 守卫只拿到基线签名，无法反推基线明细；列出当前结论 id 供人工对账。
    List<String> diff = signatureEntries(findings);
    return new GuardResult(false, baselineSignature, actual, diff,
        "规则版本守卫失败：边界用例集结论集合与基线不一致，差异 id：" + String.join("；", diff));
  }

  /**
   * 重跑边界用例集后与基线签名比对。
   *
   * @param boundary 边界用例 jsonl
   * @param ruleSet 当前规则集（版本只用于报告）
   * @param baselineSignature 基线签名
   * @return 守卫结果
   */
  public static GuardResult verifyBoundary(
      Path boundary, RuleSet ruleSet, String baselineSignature) throws IOException {
    List<Finding> all = new ArrayList<>();
    for (BoundaryCases.Case boundaryCase : BoundaryCases.load(boundary)) {
      all.addAll(AuditRunner.run(boundaryCase.items()).findings());
    }
    GuardResult result = verify(all, baselineSignature);
    if (!result.passed()) {
      throw new IllegalStateException("规则版本守卫失败（规则集版本 " + ruleSet.version()
          + "）：" + result.message());
    }
    return result;
  }

  /** @param boundary 边界用例 jsonl @return 边界用例集跑出的结论集合签名 */
  public static String boundarySignature(Path boundary) throws IOException {
    List<Finding> all = new ArrayList<>();
    for (BoundaryCases.Case boundaryCase : BoundaryCases.load(boundary)) {
      all.addAll(AuditRunner.run(boundaryCase.items()).findings());
    }
    return signature(all);
  }

  /**
   * 落规则版本报告：规则条数 / 依据文件 / 变更摘要 / 基线与当前签名。
   */
  public static void writeReport(
      Path reportsDir, Path yaml, RuleSet ruleSet, List<Finding> current, GuardResult result)
      throws IOException {
    Files.createDirectories(reportsDir);
    String summary = "";
    if (yaml != null && Files.exists(yaml)) {
      for (String line : Files.readAllLines(yaml, StandardCharsets.UTF_8)) {
        if (line.startsWith("change_summary:")) {
          summary = line.substring("change_summary:".length()).trim();
        }
      }
    }
    StringBuilder sb = new StringBuilder();
    sb.append("# 规则版本守卫报告\n\n");
    sb.append("- 规则集版本：").append(ruleSet.version()).append("\n");
    sb.append("- 规则条数：").append(ruleSet.rules().size()).append("\n");
    sb.append("- 变更摘要：").append(summary.isEmpty() ? "（未记录）" : summary).append("\n");
    sb.append("- 静态校验错误数：").append(ruleSet.staticErrors().size()).append("\n");
    sb.append("- 边界用例结论数：").append(current.size()).append("\n");
    sb.append("- 基线签名：").append(result.baselineSignature()).append("\n");
    sb.append("- 当前签名：").append(result.actualSignature()).append("\n");
    sb.append("- 守卫结论：").append(result.passed() ? "通过" : "失败").append("\n");
    if (!result.diffIds().isEmpty()) {
      sb.append("- 差异 id：").append(String.join("；", result.diffIds())).append("\n");
    }
    sb.append("\n## 规则与依据留痕\n\n");
    sb.append("| 规则 | 算子 | 依据定位 | 经验推断 | 版本 |\n|---|---|---|---|---|\n");
    Map<String, RuleDefinition> definitions = new LinkedHashMap<>(ruleSet.rules());
    for (Map.Entry<String, RuleDefinition> entry : definitions.entrySet()) {
      RuleDefinition definition = entry.getValue();
      sb.append("| ").append(definition.id()).append(" | ").append(definition.operator())
        .append(" | ").append(definition.basisRef()).append(" | ")
        .append(definition.empirical() ? "是" : "否").append(" | ")
        .append(definition.version()).append(" |\n");
    }
    Files.writeString(reportsDir.resolve("rule-versions.md"), sb.toString(), StandardCharsets.UTF_8);
  }
}
