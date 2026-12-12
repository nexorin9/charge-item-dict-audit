package com.chaosforge.dictaudit.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * R1 同码重复判定：算子 {@code groupBy(code).count > 1} → 命中全部同码行。
 */
class R1SameCodeRuleTest {

  private static ChargeItem item(String code, String name, int row) {
    return ChargeItem.builder()
        .code(code)
        .name(name)
        .source(new SourceRef("price_table.xlsx", row, "2024年版", SourceKind.FILE_DROP))
        .build();
  }

  @Test
  @DisplayName("组内两条同码：两条都命中，且各带自己的原文行号")
  void hitsAllRowsOfDuplicateGroup() {
    List<ChargeItem> items = new ArrayList<>();
    items.add(item("A1", "一般诊察费", 3));
    items.add(item("A2", "住院诊察费", 4));
    items.add(item("A1", "一般诊察费（普通门诊）", 5));

    List<Finding> findings = R1SameCodeRule.evaluate(items);

    assertEquals(2, findings.size(), "同码组内两行都应命中");
    assertEquals(3, findings.get(0).source().sourceRow(), "第一条命中的原文行号应为 3");
    assertEquals(5, findings.get(1).source().sourceRow(), "第二条命中的原文行号应为 5");
    assertEquals(Verdict.DUPLICATE, findings.get(0).verdict(), "同码重复应判为 duplicate");
    assertEquals(1, R1SameCodeRule.countDuplicateGroups(items), "同码组数应为 1");
  }

  @Test
  @DisplayName("无重复：不产出任何结论")
  void noFindingWhenCodesAreUnique() {
    List<ChargeItem> items = new ArrayList<>();
    items.add(item("A1", "一般诊察费", 3));
    items.add(item("A2", "住院诊察费", 4));

    assertTrue(R1SameCodeRule.evaluate(items).isEmpty(), "编码互不相同时不应命中");
    assertEquals(0, R1SameCodeRule.countDuplicateGroups(items), "同码组数应为 0");
  }

  @Test
  @DisplayName("依据：每条结论都带规则号与官方依据条款原文")
  void carriesBasis() {
    List<ChargeItem> items = new ArrayList<>();
    items.add(item("A1", "甲", 3));
    items.add(item("A1", "乙", 4));

    Finding finding = R1SameCodeRule.evaluate(items).get(0);

    assertEquals("R1", finding.basis().ruleId(), "结论应带规则号");
    assertTrue(
        finding.basis().basisClause().contains("735"), "依据应指到文号，实际：" + finding.basis().basisClause());
    assertTrue(
        finding.basis().basisClause().contains("第三十八条"),
        "依据应指到条款，实际：" + finding.basis().basisClause());
    assertTrue(
        finding.basis().basisText().contains("重复收费"),
        "依据应附原文摘录，实际：" + finding.basis().basisText());
    assertTrue(!finding.basis().isEmpirical(), "R1 有官方依据，不应标经验推断");
  }

  @Test
  @DisplayName("同输入两次运行：结论集合逐条一致（幂等）")
  void isDeterministic() {
    List<ChargeItem> items = new ArrayList<>();
    items.add(item("A1", "甲", 3));
    items.add(item("A1", "乙", 4));
    items.add(item("B1", "丙", 5));

    List<Finding> first = R1SameCodeRule.evaluate(items);
    List<Finding> second = R1SameCodeRule.evaluate(items);

    assertEquals(first.size(), second.size());
    for (int i = 0; i < first.size(); i++) {
      assertEquals(first.get(i).code(), second.get(i).code());
      assertEquals(first.get(i).source().sourceRow(), second.get(i).source().sourceRow());
      assertEquals(first.get(i).basis().basisClause(), second.get(i).basis().basisClause());
    }
  }
}
