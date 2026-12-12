package com.chaosforge.dictaudit.audit;

import static com.chaosforge.dictaudit.audit.AuditTestSupport.REPORTS;
import static com.chaosforge.dictaudit.audit.AuditTestSupport.item;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.rules.Finding;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 差异合流：变化→结论对照 + 新增项目体检清单。 */
class MergeConfluenceTest {

  private static MergeConfluence.DiffGroup diff(String id, MergeConfluence.DiffKind kind,
      String code, String oldValue, String newValue, int row) {
    return new MergeConfluence.DiffGroup(id, kind, code, oldValue, newValue,
        new SourceRef("change.xlsx", row, "v2", SourceKind.FILE_DROP));
  }

  @Test
  @DisplayName("合流：改名/改挂/新增重复逐条命中且分类正确")
  void confluenceClassifiesChanges() {
    List<ChargeItem> items = List.of(
        item("N1", null, 3), item("N1", null, 4),
        item("R1", "P1", 5), item("R2", "P2", 6),
        item("DG", "Q1", 7));
    List<Finding> findings = AuditRunner.run(items).findings();
    List<MergeConfluence.DiffGroup> diffs = List.of(
        diff("c1", MergeConfluence.DiffKind.ADDED, "N1", "", "新增项", 11),
        diff("c2", MergeConfluence.DiffKind.RENAMED, "R1", "旧名称", "新名称", 12),
        diff("c3", MergeConfluence.DiffKind.REPARENTED, "R2", "P0", "P2", 13));

    MergeConfluence.ConfluenceResult result = MergeConfluence.merge(diffs, items, findings);

    assertEquals(3, result.changes().size(), "对照条数与输入差异条数一致");
    assertEquals(3, result.counts().get("差异条数"));
    assertTrue(result.changes().get(0).hint().contains("新增项专项体检"));
    assertTrue(result.changes().get(1).hint().contains("名称变更待同步"));
    assertTrue(result.changes().get(1).hint().contains("旧名称"));
    assertTrue(result.changes().get(2).hint().contains("层级变更影响统计口径"));
    assertTrue(result.changes().get(2).hint().contains("P0"));
    assertTrue(result.changes().get(0).findings().stream()
        .anyMatch(f -> f.basis().ruleId().equals("R1")), "新增重复应关联 R1 结论");
  }

  @Test
  @DisplayName("新增项清单：逐条带源行号，CSV 与 Markdown 落 reports/")
  void addedChecklistHasSourceRows() throws Exception {
    List<ChargeItem> items = List.of(
        item("N1", null, 3), item("N1", null, 4),
        item("N2", "MISSING", 5));
    List<Finding> findings = AuditRunner.run(items).findings();
    List<MergeConfluence.DiffGroup> diffs = List.of(
        diff("c1", MergeConfluence.DiffKind.ADDED, "N1", "", "", 11),
        diff("c2", MergeConfluence.DiffKind.ADDED, "N2", "", "", 12));

    MergeConfluence.ConfluenceResult result = MergeConfluence.merge(diffs, items, findings);
    assertTrue(result.addedChecklist().size() >= 3,
        "新增项应命中同码与孤儿结论，实际 " + result.addedChecklist().size());
    for (Finding finding : result.addedChecklist()) {
      assertTrue(finding.source().sourceRow() >= 3);
    }

    MergeConfluence.writeReports(REPORTS, result);
    String csv = Files.readString(REPORTS.resolve("added-items-checklist.csv"), StandardCharsets.UTF_8);
    String md = Files.readString(REPORTS.resolve("merge-confluence.md"), StandardCharsets.UTF_8);
    assertTrue(Files.exists(REPORTS.resolve("merge-confluence.csv")));
    assertTrue(csv.contains("source_row"));
    assertTrue(md.contains("本版价表变更与体检对照表"));
    assertTrue(md.contains("新增项目体检清单"));
  }

  @Test
  @DisplayName("停用 / 重复差异也进入对照，空差异不产出清单")
  void otherDiffKinds() {
    List<ChargeItem> items = List.of(item("S", null, 3, com.chaosforge.dictaudit.model.Status.DISABLED,
        "01", "010000001", "含检查"));
    List<Finding> findings = AuditRunner.run(items).findings();
    List<MergeConfluence.DiffGroup> diffs = List.of(
        diff("c1", MergeConfluence.DiffKind.REMOVED, "S", "启用", "停用", 11),
        diff("c2", MergeConfluence.DiffKind.DUPLICATED, "S", "", "", 12));

    MergeConfluence.ConfluenceResult result = MergeConfluence.merge(diffs, items, findings);
    assertEquals(2, result.changes().size());
    assertTrue(result.changes().get(0).hint().contains("停用项"));
    assertTrue(result.changes().get(1).hint().contains("抗重"));
    assertTrue(result.addedChecklist().isEmpty());

    MergeConfluence.ConfluenceResult empty = MergeConfluence.merge(
        new ArrayList<>(), items, findings);
    assertTrue(empty.changes().isEmpty());
    assertTrue(empty.addedChecklist().isEmpty());
  }
}
