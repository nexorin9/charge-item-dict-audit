package com.chaosforge.dictaudit.audit;

import static com.chaosforge.dictaudit.audit.AuditTestSupport.BOUNDARY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.rules.Finding;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** tests/cases/audit-boundary.jsonl 全部用例接入 mvn test。 */
class BoundaryCaseSetTest {

  @Test
  @DisplayName("边界用例集：≥10 组全部加载并可重跑")
  void loadsAndRunsAllBoundaryCases() throws Exception {
    List<BoundaryCases.Case> cases = BoundaryCases.load(BOUNDARY);
    assertTrue(cases.size() >= 10, "边界用例至少 10 组，实际 " + cases.size());
    for (BoundaryCases.Case boundaryCase : cases) {
      assertFalse(boundaryCase.items().isEmpty(), boundaryCase.id() + " 用例条目为空");
      AuditRunner.AuditRunResult result = AuditRunner.run(boundaryCase.items());
      for (Finding finding : result.findings()) {
        assertTrue(finding.source().sourceRow() >= 1,
            boundaryCase.id() + " 结论缺源行号");
      }
      assertCase(boundaryCase, result);
    }
  }

  private void assertCase(BoundaryCases.Case boundaryCase, AuditRunner.AuditRunResult result) {
    switch (boundaryCase.id()) {
      case "self-loop": {
        assertEquals(1, result.cycleCount(), boundaryCase.expect());
        CycleDetector.Cycle cycle = R2CycleRule.analyze(boundaryCase.items()).cycles().get(0);
        assertEquals(1, cycle.path().size());
        assertEquals(3, cycle.sources().get(0).sourceRow());
        break;
      }
      case "mutual-cycle": {
        assertEquals(1, result.cycleCount(), boundaryCase.expect());
        CycleDetector.Cycle cycle = R2CycleRule.analyze(boundaryCase.items()).cycles().get(0);
        assertTrue(cycle.path().contains("MC1"));
        assertTrue(cycle.path().contains("MC2"));
        assertTrue(cycle.pathSourceRows().contains(4));
        assertTrue(cycle.pathSourceRows().contains(5));
        break;
      }
      case "deep-chain": {
        assertEquals(0, result.cycleCount());
        assertTrue(AuditRunner.maxDepth(boundaryCase.items()) >= 1000, boundaryCase.expect());
        break;
      }
      case "long-chain": {
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("结果可能不可靠")),
            boundaryCase.expect());
        break;
      }
      case "cross-source-conflict": {
        assertEquals(2, R3DanglingParentRule.analyze(boundaryCase.items()).conflictCount(),
            boundaryCase.expect());
        assertEquals(2, result.byRule("R3").size(), "冲突双记，不单方裁定");
        break;
      }
      case "missing-parent": {
        assertEquals(1, R3DanglingParentRule.analyze(boundaryCase.items()).orphanCount(),
            boundaryCase.expect());
        break;
      }
      case "duplicate-code": {
        assertEquals(2, result.byRule("R1").size(), boundaryCase.expect());
        break;
      }
      case "disabled-parent": {
        assertEquals(1, R3DanglingParentRule.analyze(boundaryCase.items()).disabledParentCount(),
            boundaryCase.expect());
        break;
      }
      case "category-mismatch": {
        assertEquals(1, R4CategoryRule.analyze(boundaryCase.items()).mismatchCount(),
            boundaryCase.expect());
        break;
      }
      case "no-official": {
        assertEquals(1, R4CategoryRule.analyze(boundaryCase.items()).notApplicableCount());
        assertTrue(result.byRule("R4").isEmpty(), boundaryCase.expect());
        break;
      }
      case "multi-parent": {
        assertEquals(2, R7MultiParentRule.countEmpirical(result.byRule("R7")),
            boundaryCase.expect());
        break;
      }
      case "unknown-category": {
        assertEquals(1, R4CategoryRule.analyze(boundaryCase.items()).unknownCategoryCount(),
            boundaryCase.expect());
        assertTrue(result.byRule("R4").get(0).name().contains("映射表未收录该类别"));
        break;
      }
      case "no-content": {
        assertTrue(ContentParser.parse(boundaryCase.items().get(0).content()).notDeclared(),
            boundaryCase.expect());
        break;
      }
      case "root-item": {
        assertEquals(1, R3DanglingParentRule.analyze(boundaryCase.items()).ambiguousCount(),
            boundaryCase.expect());
        assertTrue(result.byRule("R3").isEmpty(), "歧义项不判定");
        break;
      }
      case "parse-error": {
        assertEquals(1, R4CategoryRule.analyze(boundaryCase.items()).parseErrorCount(),
            boundaryCase.expect());
        break;
      }
      default:
        throw new AssertionError("未覆盖的边界用例：" + boundaryCase.id());
    }
  }
}
