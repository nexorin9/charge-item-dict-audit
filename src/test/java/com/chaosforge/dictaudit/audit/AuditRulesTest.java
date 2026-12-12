package com.chaosforge.dictaudit.audit;

import static com.chaosforge.dictaudit.audit.AuditTestSupport.item;
import static com.chaosforge.dictaudit.audit.AuditTestSupport.sourceItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.Status;
import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** R2 / R3 / R4 / R7 规则单测（各 ≥3 条）。 */
class AuditRulesTest {

  @Test
  @DisplayName("R2-1 自环：环上节点出结论并带源行号")
  void r2SelfLoopFinding() {
    List<Finding> findings = R2CycleRule.evaluate(List.of(item("S", "S", 9)));

    assertEquals(1, findings.size());
    assertEquals("S", findings.get(0).code());
    assertEquals(9, findings.get(0).source().sourceRow());
    assertEquals("R2", findings.get(0).basis().ruleId());
    assertEquals(Verdict.DUPLICATE, findings.get(0).verdict());
  }

  @Test
  @DisplayName("R2-2 互环：两端各一条结论，行号各自保留")
  void r2MutualCycleFindings() {
    List<Finding> findings = R2CycleRule.evaluate(
        List.of(item("A", "B", 11), item("B", "A", 12)));

    assertEquals(2, findings.size());
    assertTrue(findings.stream().anyMatch(f -> f.code().equals("A") && f.source().sourceRow() == 11));
    assertTrue(findings.stream().anyMatch(f -> f.code().equals("B") && f.source().sourceRow() == 12));
  }

  @Test
  @DisplayName("R2-3 无环：不出结论；依据取自规则集")
  void r2NoCycleAndBasisFromRuleSet() {
    assertTrue(R2CycleRule.evaluate(List.of(item("A", null, 3), item("B", "A", 4))).isEmpty());
    assertEquals(RuleSet.builtin().get("R2").basisText(), R2CycleRule.BASIS.basisText());
    assertEquals(RuleSet.builtin().get("R2").basisRef(), R2CycleRule.BASIS.basisClause());
  }

  @Test
  @DisplayName("R3-1 挂停用父级：判挂停用，带源行号")
  void r3DisabledParent() {
    List<ChargeItem> items = List.of(
        item("P", null, 3, Status.DISABLED, "01", "010000001", "含诊察"),
        item("C", "P", 4));

    R3DanglingParentRule.Analysis analysis = R3DanglingParentRule.analyze(items);
    assertEquals(1, analysis.disabledParentCount());
    assertEquals(1, analysis.count(R3DanglingParentRule.Kind.DISABLED_PARENT));
    List<Finding> findings = R3DanglingParentRule.evaluate(items);
    assertEquals(1, findings.size());
    assertEquals("C", findings.get(0).code());
    assertEquals(4, findings.get(0).source().sourceRow());
    assertTrue(findings.get(0).name().contains("挂停用父级"));
  }

  @Test
  @DisplayName("R3-2 父级不存在：判孤儿，与停用分类互不混淆")
  void r3Orphan() {
    List<ChargeItem> items = List.of(item("C", "MISSING", 8));

    R3DanglingParentRule.Analysis analysis = R3DanglingParentRule.analyze(items);
    assertEquals(1, analysis.orphanCount());
    assertEquals(0, analysis.disabledParentCount());
    List<Finding> findings = R3DanglingParentRule.evaluate(items);
    assertEquals(1, findings.size());
    assertTrue(findings.get(0).name().contains("孤儿"));
    assertEquals(8, findings.get(0).source().sourceRow());
  }

  @Test
  @DisplayName("R3-3 根节点歧义：不进候选表，只计数据质量行")
  void r3RootAmbiguousIsNotFinding() {
    List<ChargeItem> items = List.of(item("ROOT", null, 5));

    R3DanglingParentRule.Analysis analysis = R3DanglingParentRule.analyze(items);
    assertEquals(1, analysis.ambiguousCount());
    assertTrue(R3DanglingParentRule.evaluate(items).isEmpty());
  }

  @Test
  @DisplayName("R3-4 跨源父级冲突：双记且不单方裁定")
  void r3CrossSourceConflictDoubleRecorded() {
    List<ChargeItem> items = List.of(
        sourceItem("X", "P1", 10, "a.xlsx"),
        sourceItem("X", "P2", 11, "b.xlsx"));

    R3DanglingParentRule.Analysis analysis = R3DanglingParentRule.analyze(items);
    assertEquals(2, analysis.conflictCount());
    assertEquals(0, analysis.orphanCount(), "冲突时不做单方裁定，不另判孤儿");
    List<Finding> findings = R3DanglingParentRule.evaluate(items);
    assertEquals(2, findings.size());
    assertTrue(findings.stream().allMatch(f -> f.name().contains("跨源父级冲突")));
    assertTrue(findings.stream().anyMatch(f -> f.source().sourceFile().equals("a.xlsx")));
    assertTrue(findings.stream().anyMatch(f -> f.source().sourceFile().equals("b.xlsx")));
  }

  @Test
  @DisplayName("R4-1 类别错挂：命中并给出两侧取值与源行号")
  void r4Mismatch() {
    List<ChargeItem> items = List.of(item("C", null, 6, Status.ACTIVE, "02", "010101001", "含检查"));

    assertEquals(1, R4CategoryRule.analyze(items).mismatchCount());
    List<Finding> findings = R4CategoryRule.evaluate(items);
    assertEquals(1, findings.size());
    assertTrue(findings.get(0).name().contains("02(诊察)"));
    assertTrue(findings.get(0).name().contains("01(床位)"));
    assertEquals(6, findings.get(0).source().sourceRow());
  }

  @Test
  @DisplayName("R4-2 类别一致：不命中")
  void r4Match() {
    List<ChargeItem> items = List.of(item("C", null, 6, Status.ACTIVE, "01", "010101001", "含检查"));

    assertEquals(1, R4CategoryRule.analyze(items).count(R4CategoryRule.Status.MATCH));
    assertTrue(R4CategoryRule.evaluate(items).isEmpty());
  }

  @Test
  @DisplayName("R4-3 无官方码：not_applicable，不进候选表也不进分母")
  void r4NotApplicable() {
    List<ChargeItem> items = List.of(item("C", null, 6, Status.ACTIVE, "01", null, "含检查"));

    R4CategoryRule.Analysis analysis = R4CategoryRule.analyze(items);
    assertEquals(1, analysis.notApplicableCount());
    assertEquals(0, analysis.applicableCount());
    assertEquals(1, R4CategoryRule.countNotApplicable(items));
    assertTrue(R4CategoryRule.evaluate(items).isEmpty());
  }

  @Test
  @DisplayName("R4-4 类别码未收录：标 unknown 并给中文说明")
  void r4UnknownCategory() {
    List<Finding> findings = R4CategoryRule.evaluate(
        List.of(item("C", null, 6, Status.ACTIVE, "99", "010101001", "含检查")));

    assertEquals(1, findings.size());
    assertTrue(findings.get(0).name().contains("映射表未收录该类别"));
  }

  @Test
  @DisplayName("R4-5 官方码格式错误：标 parse_error")
  void r4ParseError() {
    R4CategoryRule.Analysis analysis = R4CategoryRule.analyze(
        List.of(item("C", null, 6, Status.ACTIVE, "01", "12345", "含检查")));

    assertEquals(1, analysis.parseErrorCount());
    assertEquals(1, R4CategoryRule.evaluate(List.of(
        item("C", null, 6, Status.ACTIVE, "01", "12345", "含检查"))).size());
  }

  @Test
  @DisplayName("R7-1 多重挂接：命中且经验推断待确认")
  void r7MultiParent() {
    List<ChargeItem> items = List.of(item("M", "P1", 7), item("M", "P2", 8));

    List<Finding> findings = R7MultiParentRule.evaluate(items);
    assertEquals(2, findings.size());
    assertTrue(findings.stream().allMatch(f -> f.name().contains("待确认")));
    assertTrue(findings.stream().allMatch(f -> f.basis().isEmpirical()));
    assertEquals("R7", findings.get(0).basis().ruleId());
  }

  @Test
  @DisplayName("R7-2 单父级：不命中")
  void r7SingleParentNoFinding() {
    assertTrue(R7MultiParentRule.evaluate(
        List.of(item("M", "P1", 7), item("N", "P1", 8))).isEmpty());
  }

  @Test
  @DisplayName("R7-3 经验推断单独计数，不混入官方依据规则")
  void r7EmpiricalCountedSeparately() {
    List<Finding> findings = R7MultiParentRule.evaluate(List.of(item("M", "P1", 7), item("M", "P2", 8)));
    assertEquals(2, R7MultiParentRule.countEmpirical(findings));
    assertFalse(RuleSet.builtin().get("R7").empirical() == false);
    assertTrue(RuleSet.builtin().get("R1").basisText().contains("重复收费"));
  }
}
