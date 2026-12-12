package com.chaosforge.dictaudit.audit;

import static com.chaosforge.dictaudit.audit.AuditTestSupport.item;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tarjan 环路径、环上节点与源行号。 */
class CycleDetectorTest {

  @Test
  @DisplayName("自环：路径长度为 1，带源行号")
  void selfLoopHasSingleNodePath() {
    List<ChargeItem> items = List.of(item("A", "A", 7));
    CycleDetector.Analysis analysis = CycleDetector.analyze(items);

    assertTrue(analysis.hasCycle());
    assertEquals(1, analysis.cycles().size());
    CycleDetector.Cycle cycle = analysis.cycles().get(0);
    assertEquals(1, cycle.path().size(), "自环路径长度应为 1");
    assertEquals("A", cycle.path().get(0));
    assertEquals(1, cycle.nodes().size());
    assertEquals(7, cycle.sources().get(0).sourceRow());
    assertTrue(cycle.isClosed());
  }

  @Test
  @DisplayName("互环：A→B→A，两端都带源行号")
  void mutualCycleHasTwoNodePath() {
    List<ChargeItem> items = List.of(item("A", "B", 3), item("B", "A", 4));
    CycleDetector.Cycle cycle = CycleDetector.analyze(items).cycles().get(0);

    assertEquals(3, cycle.path().size(), "路径 A→B→A 闭合，共 3 个节点项");
    assertEquals("A", cycle.path().get(0));
    assertEquals("A", cycle.path().get(2));
    assertEquals(2, cycle.nodes().size());
    assertEquals(2, cycle.sources().size());
    assertEquals(3, cycle.pathSourceRows().size(), "路径含闭合终点，行号逐一对应");
    assertTrue(cycle.pathSourceRows().contains(3));
    assertTrue(cycle.pathSourceRows().contains(4));
  }

  @Test
  @DisplayName("两个独立环：给出两个环，路径各自闭合")
  void findsMultipleCycles() {
    List<ChargeItem> items = List.of(
        item("A", "B", 3), item("B", "A", 4),
        item("C", "D", 5), item("D", "C", 6));
    CycleDetector.Analysis analysis = CycleDetector.analyze(items);

    assertEquals(2, analysis.cycles().size());
    for (CycleDetector.Cycle cycle : analysis.cycles()) {
      assertTrue(cycle.isClosed(), "每个环路径都应闭合：" + cycle);
      assertEquals(2, cycle.nodes().size());
    }
  }

  @Test
  @DisplayName("深树底部成环：仍能给出完整环路径")
  void findsCycleAtBottomOfDeepTree() {
    List<ChargeItem> items = new ArrayList<>();
    for (int i = 1; i <= 1200; i++) {
      String code = "D" + i;
      String parent = i == 1 ? null : "D" + (i - 1);
      if (i == 1198) {
        parent = "D1200";
      }
      items.add(item(code, parent, i + 2));
    }
    CycleDetector.Analysis analysis = CycleDetector.analyze(items);

    assertEquals(1, analysis.cycles().size(), "深树底部两节点环应被找到");
    CycleDetector.Cycle cycle = analysis.cycles().get(0);
    assertTrue(cycle.path().contains("D1198"));
    assertTrue(cycle.path().contains("D1200"));
  }

  @Test
  @DisplayName("1200 层深链无环：不误报")
  void deepChainHasNoCycle() {
    List<ChargeItem> items = new ArrayList<>();
    for (int i = 1; i <= 1200; i++) {
      items.add(item("C" + i, i == 1 ? null : "C" + (i - 1), i + 2));
    }
    CycleDetector.Analysis analysis = CycleDetector.analyze(items);

    assertFalse(analysis.hasCycle());
    assertTrue(analysis.reliable());
    assertTrue(AuditRunner.maxDepth(items) >= 1000, "最大层级深度应 ≥1000");
  }

  @Test
  @DisplayName("2 万节点超长链：显式告警且不静默吞掉")
  void longChainWarnsExplicitly() {
    List<ChargeItem> items = new ArrayList<>();
    for (int i = 1; i <= 20000; i++) {
      items.add(item("L" + i, i == 1 ? null : "L" + (i - 1), i + 2));
    }
    CycleDetector.Analysis analysis = CycleDetector.analyze(items);

    assertFalse(analysis.reliable());
    assertTrue(analysis.warningText().contains("结果可能不可靠"),
        "告警文本必须含「结果可能不可靠」，实际：" + analysis.warningText());
    assertEquals(20000, analysis.nodeCount());
  }

  @Test
  @DisplayName("布尔兼容语义：我方判有环则 containsCycle 为 true")
  void booleanCompatibility() {
    assertTrue(CycleDetector.containsCycle(List.of(item("S", "S", 3))));
    assertTrue(CycleDetector.containsCycle(List.of(item("A", "B", 3), item("B", "A", 4))));
    assertFalse(CycleDetector.containsCycle(List.of(item("A", null, 3), item("B", "A", 4))));
  }

  @Test
  @DisplayName("确定性：同输入两次运行环路径一致")
  void deterministic() {
    List<ChargeItem> items = List.of(
        item("A", "B", 3), item("B", "C", 4), item("C", "A", 5), item("D", null, 6));
    CycleDetector.Analysis first = CycleDetector.analyze(items);
    CycleDetector.Analysis second = CycleDetector.analyze(items);

    assertEquals(first.cycles().size(), second.cycles().size());
    assertEquals(first.cycles().get(0).path(), second.cycles().get(0).path());
    assertEquals(first.warningText(), second.warningText());
  }
}
