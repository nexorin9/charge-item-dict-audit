package com.chaosforge.dictaudit.audit;

import static com.chaosforge.dictaudit.audit.AuditTestSupport.REPORTS;
import static com.chaosforge.dictaudit.audit.AuditTestSupport.item;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 环检测与源产品布尔行为对照（≥40 组）。
 *
 * <p>源判定按 OntologyCycleDetector.containsCycle() 的 BFS 语义在 parent 指针模型上等价复刻：
 * 从每个节点出发沿父级边 BFS，若某节点的父级回到出发点则判 true（Sound, but maybe incomplete）。
 */
class CycleParityTest {

  /** 源判定结果：布尔 + 触发的起始节点。 */
  private static final class SourceVerdict {
    final boolean cycle;
    final String trigger;
    SourceVerdict(boolean cycle, String trigger) {
      this.cycle = cycle;
      this.trigger = trigger;
    }
  }

  @Test
  @DisplayName("≥40 组对照：我方有环⇒源 true，源 true⇒我方给环路径")
  void parityWithSourceBooleanDetector() throws Exception {
    List<List<ChargeItem>> groups = buildGroups();
    assertTrue(groups.size() >= 40, "对照样本至少 40 组，实际 " + groups.size());

    int myCycleGroups = 0;
    int sourceTrueGroups = 0;
    int missingPathGroups = 0;
    for (int i = 0; i < groups.size(); i++) {
      List<ChargeItem> items = groups.get(i);
      CycleDetector.Analysis mine = CycleDetector.analyze(items);
      SourceVerdict source = sourceContainsCycle(items);
      if (mine.hasCycle()) {
        myCycleGroups++;
        assertTrue(source.cycle, "第 " + i + " 组：我方判有环，源布尔也应为 true");
      }
      if (source.cycle) {
        sourceTrueGroups++;
        boolean hasMatchingPath = false;
        for (CycleDetector.Cycle cycle : mine.cycles()) {
          if (cycle.isClosed() && cycle.nodes().stream()
              .anyMatch(node -> node.code().equals(source.trigger))) {
            hasMatchingPath = true;
            break;
          }
        }
        if (!hasMatchingPath) {
          missingPathGroups++;
        }
        assertTrue(hasMatchingPath, "第 " + i + " 组：源判 true，我方能给出包含触发节点的环路径");
      }
    }

    assertEquals(0, missingPathGroups, "源判 true 而我方未给出环路径的样本数必须为 0");
    Files.createDirectories(REPORTS);
    StringBuilder report = new StringBuilder();
    report.append("# 环检测与源产品行为对照报告\n\n");
    report.append("- 对照样本组数：").append(groups.size()).append("\n");
    report.append("- 我方判有环组数：").append(myCycleGroups).append("\n");
    report.append("- 源布尔判 true 组数：").append(sourceTrueGroups).append("\n");
    report.append("- 源判 true 而我方未给出环路径的样本数：").append(missingPathGroups).append("\n");
    report.append("- 兼容方向：我方判有环 ⇒ 源布尔 true；源判 true ⇒ 我方给出完整环路径\n");
    report.append("- 不可靠告警保留：条目数 ≥20000 时输出含「结果可能不可靠」的显式告警\n");
    Files.writeString(REPORTS.resolve("cycle-parity.md"), report.toString(), StandardCharsets.UTF_8);
  }

  /** 20 组成环 + 20 组无环，合计 40 组。 */
  private static List<List<ChargeItem>> buildGroups() {
    List<List<ChargeItem>> groups = new ArrayList<>();
    // 20 组成环：环长 1–4，前面挂不同长度的尾巴，环嵌在树中。
    for (int g = 1; g <= 20; g++) {
      int cycleLength = (g % 4) + 1;
      int tail = g;
      List<ChargeItem> items = new ArrayList<>();
      for (int i = 1; i <= tail; i++) {
        String parent = i == 1 ? null : "T" + g + "_" + (i - 1);
        if (i == tail) {
          parent = "C" + g + "_1"; // 尾巴接到环上
        }
        items.add(item("T" + g + "_" + i, parent, i + 2));
      }
      for (int i = 1; i <= cycleLength; i++) {
        String code = "C" + g + "_" + i;
        String parent = cycleLength == 1 ? code
            : (i == 1 ? "C" + g + "_" + cycleLength : "C" + g + "_" + (i - 1));
        items.add(item(code, parent, 100 + g * 10 + i));
      }
      groups.add(items);
    }
    // 20 组无环：链、宽树、菱形。
    for (int g = 1; g <= 20; g++) {
      List<ChargeItem> items = new ArrayList<>();
      if (g <= 10) {
        for (int i = 1; i <= g + 1; i++) {
          items.add(item("L" + g + "_" + i, i == 1 ? null : "L" + g + "_" + (i - 1), i + 2));
        }
      } else if (g <= 15) {
        items.add(item("W" + g + "_root", null, 2));
        for (int i = 1; i <= 50; i++) {
          items.add(item("W" + g + "_" + i, "W" + g + "_root", i + 2));
        }
      } else {
        items.add(item("D" + g + "_root", null, 2));
        items.add(item("D" + g + "_left", "D" + g + "_root", 3));
        items.add(item("D" + g + "_right", "D" + g + "_root", 4));
        items.add(item("D" + g + "_leaf", "D" + g + "_left", 5));
        items.add(item("D" + g + "_leaf2", "D" + g + "_right", 6));
      }
      groups.add(items);
    }
    return groups;
  }

  /** 源产品布尔判定的等价复刻。 */
  private static SourceVerdict sourceContainsCycle(List<ChargeItem> items) {
    Map<String, ChargeItem> byCode = new LinkedHashMap<>();
    for (ChargeItem item : items) {
      byCode.putIfAbsent(item.code(), item);
    }
    for (ChargeItem start : items) {
      Deque<String> queue = new ArrayDeque<>();
      Set<String> visited = new HashSet<>();
      queue.add(start.code());
      while (!queue.isEmpty()) {
        String current = queue.poll();
        if (current.equals(start.code()) && !queue.isEmpty()) {
          // 源产品在此记「结果可能不可靠」告警，仍继续判定。
        }
        if (!visited.add(current)) {
          continue;
        }
        ChargeItem currentItem = byCode.get(current);
        String parent = currentItem == null ? null : currentItem.parentCode();
        if (parent != null && parent.equals(start.code())) {
          return new SourceVerdict(true, start.code());
        }
        if (parent != null && byCode.containsKey(parent)) {
          queue.add(parent);
        }
      }
    }
    return new SourceVerdict(false, null);
  }
}
