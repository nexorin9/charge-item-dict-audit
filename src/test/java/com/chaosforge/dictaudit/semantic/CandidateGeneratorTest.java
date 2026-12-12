package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CandidateGeneratorTest {

  @Test
  void 六路召回分别命中并记录通道标记() {
    ChargeItem base = Fixture.item("0101", "彩色多普勒超声检查", "含图像采集", "国家",
        List.of("彩超"), "A01");
    ChargeItem alias = Fixture.item("0102", "彩超", "含图像采集", "国家", List.of(), "A01");
    CandidateGenerator.Result result = CandidateGenerator.generate(List.of(base, alias), 100);
    assertEquals(1, result.size());
    CandidatePair pair = result.pairs().get(0);
    assertTrue(pair.recallChannels().contains(CandidateGenerator.CH_ALIAS));
    assertTrue(pair.recallChannels().contains(CandidateGenerator.CH_CATEGORY));
    assertTrue(pair.recallChannels().contains(CandidateGenerator.CH_CONTENT));
    assertTrue(pair.riskScore() > 0);

    ChargeItem pinyin = Fixture.item("0201", "彩色多普勒超声检查", "含图像采集", "国家", List.of(), "B01");
    ChargeItem pinyinPeer = Fixture.item("0202", "采色多普勒超声检查", "含图像采集", "国家", List.of(), "B01");
    CandidatePair pinyinPair = CandidateGenerator.generate(List.of(pinyin, pinyinPeer), 10)
        .pairs().get(0);
    assertTrue(pinyinPair.recallChannels().contains(CandidateGenerator.CH_PINYIN));

    ChargeItem official = ChargeItem.builder().code("0301").name("甲项目").content("内涵甲")
        .officialCode("140200001").source(Fixture.item("0301", "甲", "内涵甲").source()).build();
    ChargeItem officialPeer = ChargeItem.builder().code("0302").name("乙项目").content("内涵乙")
        .officialCode("140200002").source(Fixture.item("0302", "乙", "内涵乙").source()).build();
    CandidatePair officialPair = CandidateGenerator.generate(List.of(official, officialPeer), 10)
        .pairs().get(0);
    assertTrue(officialPair.recallChannels().contains(CandidateGenerator.CH_OFFICIAL));
  }

  @Test
  void 同码对去重保留召回路最多的并合并全部路() {
    ChargeItem left = Fixture.item("0401", "静脉输液", "含药液配制", "国家", List.of("静脉滴注"), "C01");
    ChargeItem right = Fixture.item("0402", "静脉滴注", "含药液配制", "国家", List.of(), "C01");
    // 两次召回指向同一 code 对：手工构造不同通道的重复对
    CandidatePair first = new CandidatePair(left, right, CandidatePair.channels("name_norm"), 0.5);
    CandidatePair second = new CandidatePair(right, left, CandidatePair.channels(
        "name_norm", "pinyin", "alias", "category", "content_keyword"), 0.9);
    CandidateGenerator.Result result = CandidateGenerator.mergeAndLimit(List.of(first, second), 10);
    assertEquals(1, result.size());
    assertEquals(5, result.pairs().get(0).recallChannels().size());
    assertTrue(result.pairs().get(0).recallChannels().contains("pinyin"));
  }

  @Test
  void 超限按风险分截断并记录截断数() {
    List<ChargeItem> items = new ArrayList<>();
    for (int i = 1; i <= 12; i++) {
      items.add(Fixture.item(String.format("05%02d", i), "项目" + i, "含内涵" + i,
          "国家", List.of(), "Z01"));
    }
    CandidateGenerator.Result result = CandidateGenerator.generate(items, 3);
    assertEquals(3, result.size());
    assertEquals(66 - 3, result.truncatedCount());
    assertEquals(66, result.beforeLimit());
    for (int i = 1; i < result.pairs().size(); i++) {
      assertTrue(result.pairs().get(i - 1).riskScore()
          >= result.pairs().get(i).riskScore());
    }
  }

  @Test
  void 字面基线独立召回并可与多路召回对照() {
    List<ChargeItem> items = List.of(
        Fixture.item("0601", "心电图检查", "含十二导联"),
        Fixture.item("0602", "心电图检查", "含十二导联"),
        Fixture.item("0603", "完全无关项目", "含另类操作"));
    LiteralBaseline.Result baseline = LiteralBaseline.recall(items, 100);
    CandidateGenerator.Result multi = CandidateGenerator.generate(items, 100);
    assertTrue(baseline.size() >= 1);
    assertTrue(multi.size() >= baseline.size());
    assertTrue(baseline.keys().contains("0601|0602"));
    assertFalse(baseline.keys().contains("0601|0603"));
    assertTrue(CandidateGenerator.editDistance("abc", "abd") == 1);
    assertEquals(1.0, CandidateGenerator.similarity("同一个", "同一个"), 1e-9);
  }
}
