package com.chaosforge.dictaudit.audit;

import static com.chaosforge.dictaudit.audit.AuditTestSupport.BOUNDARY;
import static com.chaosforge.dictaudit.audit.AuditTestSupport.REPORTS;
import static com.chaosforge.dictaudit.audit.AuditTestSupport.item;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.R1SameCodeRule;
import com.chaosforge.dictaudit.rules.RuleBasis;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 结论集合签名、版本守卫与报告。 */
class RuleVersionGuardTest {

  @TempDir Path tempDir;

  private static Finding finding(String code, String rule, Verdict verdict, String basisText) {
    return new Finding(code, "项目" + code, verdict,
        new RuleBasis(rule, "依据定位", basisText), item(code, null, 3).source());
  }

  @Test
  @DisplayName("签名-1 同集合乱序签名一致")
  void signatureIgnoresOrder() {
    List<Finding> first = List.of(finding("A", "R1", Verdict.DUPLICATE, "原文"),
        finding("B", "R3", Verdict.UNKNOWN, "原文"));
    List<Finding> second = List.of(finding("B", "R3", Verdict.UNKNOWN, "原文"),
        finding("A", "R1", Verdict.DUPLICATE, "原文"));

    assertEquals(RuleVersionGuard.signature(first), RuleVersionGuard.signature(second));
    assertEquals(64, RuleVersionGuard.signature(first).length(), "sha256 十六进制 64 位");
  }

  @Test
  @DisplayName("签名-2 仅措辞变化的依据文本不影响签名")
  void signatureIgnoresBasisWording() {
    List<Finding> before = List.of(finding("A", "R1", Verdict.DUPLICATE, "重复收费的定义"));
    List<Finding> after = List.of(finding("A", "R1", Verdict.DUPLICATE, "重复收费的定义（改写措辞）"));

    assertEquals(RuleVersionGuard.signature(before), RuleVersionGuard.signature(after));
    assertTrue(RuleVersionGuard.verify(after, RuleVersionGuard.signature(before)).passed());
  }

  @Test
  @DisplayName("签名-3 判定面变化：列出差异 id")
  void signatureDetectsVerdictChange() {
    List<Finding> baseline = List.of(finding("A", "R1", Verdict.DUPLICATE, "原文"));
    List<Finding> changed = List.of(finding("A", "R1", Verdict.UNRELATED, "原文"),
        finding("B", "R7", Verdict.UNKNOWN, "原文"));

    RuleVersionGuard.GuardResult result =
        RuleVersionGuard.verify(changed, RuleVersionGuard.signature(baseline));

    assertFalse(result.passed());
    assertTrue(result.diffIds().stream().anyMatch(id -> id.contains("A|R1|unrelated")));
    assertTrue(result.message().contains("差异 id"));
  }

  @Test
  @DisplayName("守卫-1 边界用例集重跑：基线与自身一致")
  void boundaryBaselinePasses() throws Exception {
    String baseline = RuleVersionGuard.boundarySignature(BOUNDARY);
    assertTrue(baseline.matches("[0-9a-f]{64}"));

    RuleVersionGuard.GuardResult result = RuleVersionGuard.verifyBoundary(
        BOUNDARY, RuleSet.builtin(), baseline);
    assertTrue(result.passed());
    assertTrue(result.diffIds().isEmpty());
  }

  @Test
  @DisplayName("守卫-2 基线被改动时抛错并点名规则版本")
  void boundaryGuardFailsLoudly() {
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> RuleVersionGuard.verifyBoundary(BOUNDARY, RuleSet.builtin(), "0".repeat(64)));
    assertTrue(error.getMessage().contains("规则版本守卫失败"));
    assertTrue(error.getMessage().contains("v1"));
  }

  @Test
  @DisplayName("报告：reports/rule-versions.md 记录版本、规则条数与依据定位")
  void writesRuleVersionsReport() throws Exception {
    String baseline = RuleVersionGuard.boundarySignature(BOUNDARY);
    RuleVersionGuard.GuardResult result = RuleVersionGuard.verifyBoundary(
        BOUNDARY, RuleSet.builtin(), baseline);
    List<Finding> findings = new ArrayList<>();
    for (BoundaryCases.Case boundaryCase : BoundaryCases.load(BOUNDARY)) {
      findings.addAll(AuditRunner.run(boundaryCase.items()).findings());
    }

    RuleVersionGuard.writeReport(REPORTS, Path.of("rules/rule-set-v1.yaml"),
        RuleSet.builtin(), findings, result);

    String report = Files.readString(REPORTS.resolve("rule-versions.md"), StandardCharsets.UTF_8);
    assertTrue(report.contains("规则集版本：v1"));
    assertTrue(report.contains("规则条数：7"));
    assertTrue(report.contains("R7"));
    assertTrue(report.contains("经验推断"));
    assertTrue(report.contains("守卫结论：通过"));
  }

  @Test
  @DisplayName("结论 basis_rule 带版本号：规则集版本可读")
  void ruleVersionReadable() {
    assertEquals("v1", RuleVersionGuard.version(RuleSet.builtin()));
    assertEquals("R1", R1SameCodeRule.BASIS.ruleId());
  }
}
