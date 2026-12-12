package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class R6DerivationTest {

  private static Judgement contained(CandidatePair pair) {
    return Judgement.builder().code(pair.left().code()).targetCode(pair.right().code())
        .verdict(Verdict.CONTAINED).basisClause("国务院令第735号 第三十八条第（三）项").build();
  }

  private static R6Derivation.Result derive(CandidatePair pair) {
    return new R6Derivation().derive(List.of(pair), List.of(contained(pair)));
  }

  @Test
  void 含X派生分解风险且两侧源行号与依据齐备() {
    CandidatePair pair = Fixture.pair("3101", "全身麻醉", "含气管插管及麻醉维持",
        "3102", "气管插管", "气管插管操作");
    R6Derivation.Result result = derive(pair);
    assertEquals(1, result.containedCount());
    assertEquals(1, result.riskCount());
    R6Derivation.Derivation derivation = result.derivations().get(0);
    assertEquals("3101", derivation.parentCode());
    assertEquals("3102", derivation.childCode());
    assertEquals(R6Derivation.RISK, derivation.kind());
    assertTrue(derivation.triggerWord().contains("气管插管"));
    assertEquals(3, derivation.basisRefs().size());
    assertTrue(derivation.basisRefs().stream()
        .anyMatch(ref -> ref.contains("国务院令第735号")));
    assertTrue(derivation.parentSource().sourceRow() >= 1);
    assertTrue(derivation.childSource().sourceRow() >= 1);
    assertTrue(derivation.toJson().contains("decomposable_risk"));
  }

  @Test
  void 不含X反向豁免标excluded_by_clause() {
    CandidatePair pair = Fixture.pair("3201", "基础检查费", "含常规检查，不含特殊检查",
        "3202", "特殊检查费", "特殊检查单独计价");
    R6Derivation.Result result = derive(pair);
    assertEquals(1, result.excludedCount());
    assertEquals(0, result.riskCount());
    assertEquals(R6Derivation.EXCLUDED, result.derivations().get(0).kind());
    assertTrue(result.derivations().get(0).triggerWord().contains("特殊检查"));
  }

  @Test
  void 含X且包括Y逐条派生且不重复计数() {
    ChargeItem parent = Fixture.item("3301", "冠脉造影", "含造影剂注射，包括影像采集");
    ChargeItem childA = Fixture.item("3302", "造影剂注射", "造影剂推注");
    ChargeItem childB = Fixture.item("3303", "影像采集", "影像采集操作");
    CandidatePair first = Fixture.pair(parent, childA);
    CandidatePair second = Fixture.pair(parent, childB);
    List<CandidatePair> pairs = List.of(first, second);
    List<Judgement> judgements = List.of(contained(first), contained(second));
    R6Derivation.Result result = new R6Derivation().derive(pairs, judgements);
    assertEquals(2, result.containedCount());
    assertEquals(2, result.riskCount());
    assertEquals(2, result.derivations().size());
    assertFalse(result.derivations().get(0).childCode()
        .equals(result.derivations().get(1).childCode()));
  }

  @Test
  void 含X但X不可单独计价时不派生() {
    CandidatePair pair = Fixture.pair("3401", "腹部彩超", "含胆囊检查",
        "3402", "胆囊检查", "胆囊检查不单独计价");
    R6Derivation.Result result = derive(pair);
    assertEquals(0, result.riskCount());
    assertEquals(0, result.derivations().size());
    assertEquals(1, result.skippedNotChargeable());
    assertFalse(R6Derivation.separatelyChargeable(pair.right()));
  }

  @Test
  void 只有contained结论才派生() {
    CandidatePair pair = Fixture.pair("3501", "甲", "含乙", "3502", "乙", "乙操作");
    Judgement unrelated = Judgement.builder().code("3501").targetCode("3502")
        .verdict(Verdict.UNRELATED).build();
    assertEquals(0, new R6Derivation().derive(List.of(pair), List.of(unrelated))
        .derivations().size());
    // 同一父项源码行缺失时仍按 contained 计数但不影响依据条款挂载
    List<R6Derivation.Trigger> triggers = R6Derivation.triggers("含胆囊检查，包括影像采集");
    assertEquals(2, triggers.size());
    assertEquals("胆囊检查", triggers.get(0).word());
    assertEquals("影像采集", triggers.get(1).word());
    assertTrue(new ArrayList<>(triggers).get(1).kind().equals(R6Derivation.RISK));
    assertTrue(SourceKind.FILE_DROP.code().equals("file_drop"));
    assertTrue(new SourceRef("x", 1, "", SourceKind.FILE_DROP).sourceRow() == 1);
  }
}
