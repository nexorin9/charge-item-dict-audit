package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.Verdict;
import java.util.List;
import org.junit.jupiter.api.Test;

class MinimalBasisTest {

  @Test
  void 两条原文行齐备时可下钻且Markdown与JSON一致() {
    CandidatePair pair = Fixture.pair("2101", "腹部彩超", "含胆囊检查",
        "2102", "胆囊检查", "胆囊检查操作");
    Judgement judgement = Judgement.builder().code("2101").targetCode("2102")
        .verdict(Verdict.CONTAINED).basisClause("国务院令第735号 第三十八条第（三）项")
        .build();
    MinimalBasis basis = MinimalBasis.of(pair, judgement);
    assertTrue(basis.expandable());
    assertEquals(7, basis.facts().size());
    assertEquals("左项原文行", basis.facts().get(0).label());
    assertEquals("右项原文行", basis.facts().get(1).label());
    assertEquals("依据条款", basis.facts().get(6).label());

    String markdown = basis.renderMarkdown();
    String json = basis.toJson();
    for (MinimalBasis.Fact fact : basis.facts()) {
      assertTrue(markdown.contains(fact.label()), fact.label());
      assertTrue(markdown.contains(fact.value()), fact.value());
      assertTrue(json.contains(fact.label()), fact.label());
      assertTrue(json.contains(fact.text()), fact.text());
    }
    assertTrue(json.contains("\"expandable\":true"));
  }

  @Test
  void 缺原文行时标记no_basis不可展开() {
    CandidatePair pair = new CandidatePair(
        com.chaosforge.dictaudit.model.ChargeItem.builder().code("2201").name("甲")
            .content("含甲").source(new SourceRef("", 1, "", SourceKind.FILE_DROP)).build(),
        Fixture.item("2202", "乙", "含乙"), CandidatePair.channels("test"), 1.0);
    Judgement judgement = Judgement.builder().code("2201").targetCode("2202")
        .verdict(Verdict.DUPLICATE).build();
    MinimalBasis basis = MinimalBasis.of(pair, judgement);
    assertFalse(basis.expandable());
    assertTrue(basis.renderMarkdown().contains("no_basis"));
    assertTrue(basis.toJson().contains("\"expandable\":false"));
  }

  @Test
  void 事实顺序固定内涵类别码状态条款齐备() {
    CandidatePair pair = Fixture.pair("2301", "血常规检验", "含全血细胞计数",
        "2302", "血常规检查", "含全血细胞计数");
    Judgement judgement = Judgement.builder().code("2301").targetCode("2302")
        .verdict(Verdict.DUPLICATE).build();
    MinimalBasis basis = MinimalBasis.of(pair, judgement);
    assertEquals(List.of("左项原文行", "右项原文行", "左项内涵", "右项内涵",
        "类别码", "状态", "依据条款"),
        basis.facts().stream().map(MinimalBasis.Fact::label).toList());
    assertTrue(basis.renderMarkdown().contains("启用"));
    assertTrue(basis.toJson().contains("国务院令第735号"));
  }
}
