package com.chaosforge.dictaudit.audit;

import static com.chaosforge.dictaudit.audit.AuditTestSupport.REPORTS;
import static com.chaosforge.dictaudit.audit.AuditTestSupport.item;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.R1SameCodeRule;
import com.chaosforge.dictaudit.rules.RuleBasis;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 规则依据静态校验与运行期核对：结论依据缺失数必须为 0。 */
class BasisAuditTest {

  @Test
  @DisplayName("静态校验：7 条规则均有依据与算子，无静态错误")
  void ruleSetHasBasis() {
    RuleSet ruleSet = RuleSet.builtin();

    assertEquals(7, ruleSet.rules().size());
    assertTrue(ruleSet.staticErrors().isEmpty(), String.join("；", ruleSet.staticErrors()));
    assertTrue(BasisConsistency.ruleSetHasBasis(ruleSet));
    assertTrue(ruleSet.get("R7").empirical(), "R7 须标经验推断");
  }

  @Test
  @DisplayName("静态校验：依据为空的规则触发失败")
  void emptyBasisRuleFails() throws Exception {
    java.nio.file.Path yaml = Files.createTempFile("broken-rules", ".yaml");
    Files.writeString(yaml, "version: v2\n" +
        "  R1:\n" +
        "    operator: groupBy(code).count>1\n" +
        "    document: \"\"\n" +
        "    basis_file: \"\"\n" +
        "    clause: \"\"\n" +
        "    basis_text: \"\"\n" +
        "    empirical: false\n", StandardCharsets.UTF_8);
    try {
      RuleSet broken = RuleSet.load(yaml);
      assertFalse(broken.staticErrors().isEmpty(), "依据为空应触发静态校验失败");
      assertFalse(BasisConsistency.ruleSetHasBasis(broken));
    } finally {
      Files.deleteIfExists(yaml);
    }
  }

  @Test
  @DisplayName("运行期：每条结论的规则号与依据原文都能在规则集查到")
  void runtimeConsistency() {
    List<ChargeItem> items = List.of(
        item("A", "B", 3), item("B", "A", 4),
        item("C", "MISSING", 5),
        item("D", null, 6, com.chaosforge.dictaudit.model.Status.ACTIVE,
            "02", "010101001", "含检查"),
        item("E", "P1", 7), item("E", "P2", 8));

    List<Finding> findings = new ArrayList<>(AuditRunner.run(items).findings());
    RuleSet ruleSet = RuleSet.builtin();

    assertEquals(0, BasisConsistency.missingCount(findings, ruleSet));
    BasisConsistency.requireValid(findings, ruleSet);
    for (Finding finding : findings) {
      String ruleId = finding.basis().ruleId();
      assertEquals(ruleSet.get(ruleId).basisText(), finding.basis().basisText(),
          ruleId + " 依据原文与规则集不一致");
      assertTrue(finding.source().sourceRow() >= 3);
    }
  }

  @Test
  @DisplayName("伪造不存在的 basis_rule：被拦下并报错")
  void fakeRuleIsBlocked() {
    Finding fake = new Finding("X", "伪造", Verdict.DUPLICATE,
        new RuleBasis("R99", "定位", "原文"), item("X", null, 3).source());
    List<Finding> findings = List.of(R1SameCodeRule.evaluate(
        List.of(item("A", null, 3), item("A", null, 4))).get(0), fake);

    assertEquals(1, BasisConsistency.missingCount(findings, RuleSet.builtin()));
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> BasisConsistency.requireValid(findings, RuleSet.builtin()));
    assertTrue(error.getMessage().contains("X|R99"));
  }

  @Test
  @DisplayName("报告：reports/basis-audit.md 结论依据缺失条数 = 0")
  void writesBasisAuditReport() throws Exception {
    List<ChargeItem> items = List.of(
        item("A", "B", 3), item("B", "A", 4),
        item("C", "MISSING", 5),
        item("D", null, 6, com.chaosforge.dictaudit.model.Status.ACTIVE,
            "02", "010101001", "含检查"),
        item("E", "P1", 7), item("E", "P2", 8));
    List<Finding> findings = AuditRunner.run(items).findings();
    RuleSet ruleSet = RuleSet.builtin();
    int empirical = 0;
    int withBasis = 0;
    for (com.chaosforge.dictaudit.rules.RuleDefinition definition : ruleSet.rules().values()) {
      if (definition.empirical()) {
        empirical++;
      }
      if (!definition.basisRef().isEmpty() && (!definition.basisText().isEmpty() || definition.empirical())) {
        withBasis++;
      }
    }
    int missing = BasisConsistency.missingCount(findings, ruleSet);

    Files.createDirectories(REPORTS);
    StringBuilder sb = new StringBuilder();
    sb.append("# 规则依据一致性报告\n\n");
    sb.append("| 指标 | 数值 |\n|---|---|\n");
    sb.append("| 规则条数 | ").append(ruleSet.rules().size()).append(" |\n");
    sb.append("| 有依据条数 | ").append(withBasis).append(" |\n");
    sb.append("| 经验推断条数 | ").append(empirical).append(" |\n");
    sb.append("| 结论依据缺失条数 | ").append(missing).append(" |\n");
    sb.append("\n依据文件：domain/rules/医保违规负面清单.md §3.3；")
      .append("domain/dictionaries/医保结算清单字段规范.md §3.3 / §1；")
      .append("国务院令第735号 第三十八条第（三）项。\n");
    Files.writeString(REPORTS.resolve("basis-audit.md"), sb.toString(), StandardCharsets.UTF_8);

    String report = Files.readString(REPORTS.resolve("basis-audit.md"), StandardCharsets.UTF_8);
    assertTrue(report.contains("| 结论依据缺失条数 | 0 |"));
    assertEquals(0, missing);
  }
}
