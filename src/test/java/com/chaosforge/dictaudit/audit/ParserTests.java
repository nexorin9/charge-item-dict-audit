package com.chaosforge.dictaudit.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 9 位码分段（≥10 条）、14 类映射（14 条）与内涵三词（≥8 条）。 */
class ParserTests {

  // ---------- 官方 9 位码 ----------

  @Test
  @DisplayName("9 位码-1 分段数固定为 5")
  void codeHasFiveSegments() {
    assertEquals(5, OfficialCodeParser.parse("010101001").segments().size());
  }

  @Test
  @DisplayName("9 位码-2 分段宽度 1+1+2+2+3")
  void codeSegmentWidths() {
    OfficialCodeParser.ParsedCode parsed = OfficialCodeParser.parse("010101001");
    int[] widths = {1, 1, 2, 2, 3};
    for (int i = 0; i < widths.length; i++) {
      OfficialCodeParser.Segment segment = parsed.segment(i + 1);
      assertNotNull(segment);
      assertEquals(widths[i], segment.end() - segment.start(), "第 " + (i + 1) + " 段宽度");
    }
  }

  @Test
  @DisplayName("9 位码-3 各段取值正确")
  void codeSegmentValues() {
    OfficialCodeParser.ParsedCode parsed = OfficialCodeParser.parse("123456789");
    assertEquals("1", parsed.segment(1).text());
    assertEquals("2", parsed.segment(2).text());
    assertEquals("34", parsed.segment(3).text());
    assertEquals("56", parsed.segment(4).text());
    assertEquals("789", parsed.segment(5).text());
  }

  @Test
  @DisplayName("9 位码-4 字符区间连续覆盖 0..9")
  void codeSegmentRanges() {
    OfficialCodeParser.ParsedCode parsed = OfficialCodeParser.parse("123456789");
    int cursor = 0;
    for (OfficialCodeParser.Segment segment : parsed.segments()) {
      assertEquals(cursor, segment.start());
      cursor = segment.end();
    }
    assertEquals(9, cursor);
  }

  @Test
  @DisplayName("9 位码-5 类别前缀取前两位")
  void codeCategoryPrefix() {
    assertEquals("01", OfficialCodeParser.parse("010101001").categoryPrefix());
    assertEquals("14", OfficialCodeParser.parse("140000001").categoryPrefix());
  }

  @Test
  @DisplayName("9 位码-6 类别前缀可推导 14 类费用")
  void codeDerivedCategory() {
    assertEquals("床位", OfficialCodeParser.parse("010101001").derivedCategory().name());
    assertEquals("诊察", OfficialCodeParser.parse("020101001").derivedCategory().name());
  }

  @Test
  @DisplayName("9 位码-7 8 位码标 parse_error")
  void codeTooShort() {
    OfficialCodeParser.ParsedCode parsed = OfficialCodeParser.parse("01010100");
    assertTrue(parsed.parseError());
    assertTrue(parsed.error().startsWith(OfficialCodeParser.PARSE_ERROR));
    assertFalse(parsed.valid());
  }

  @Test
  @DisplayName("9 位码-8 10 位码标 parse_error")
  void codeTooLong() {
    assertTrue(OfficialCodeParser.parse("0101010011").parseError());
  }

  @Test
  @DisplayName("9 位码-9 含字母标 parse_error 并点名位置")
  void codeNonDigit() {
    OfficialCodeParser.ParsedCode parsed = OfficialCodeParser.parse("01010A001");
    assertTrue(parsed.parseError());
    assertTrue(parsed.error().contains("第 6 位"), parsed.error());
  }

  @Test
  @DisplayName("9 位码-10 空值与前后空白处理")
  void codeNullAndTrim() {
    assertTrue(OfficialCodeParser.parse(null).parseError());
    assertTrue(OfficialCodeParser.parse(" 010101001 ").valid());
  }

  @Test
  @DisplayName("9 位码-11 未收录前缀推导为 unknown")
  void codeUnknownPrefix() {
    assertTrue(OfficialCodeParser.parse("990000001").derivedCategory().isUnknown());
  }

  // ---------- 14 类映射 ----------

  @Test
  @DisplayName("14 类映射：逐条核对 14 个类别码与类名")
  void allFourteenCategories() {
    String[] expected = {"床位", "诊察", "检查", "化验", "治疗", "手术", "护理",
        "卫生材料", "西药", "中药饮片", "中成药", "一般诊疗", "挂号", "其他"};
    assertEquals(14, CategoryMapper.size());
    assertEquals(14, CategoryMapper.all().size());
    for (int i = 0; i < expected.length; i++) {
      String code = String.format("%02d", i + 1);
      CategoryMapper.CategoryEntry entry = CategoryMapper.map(code);
      assertEquals(expected[i], entry.name(), "类别码 " + code + " 映射错误");
      assertEquals(expected[i], CategoryMapper.fromOfficialCode(code).name(),
          "官方码前缀 " + code + " 映射错误");
      assertTrue(CategoryMapper.isKnownName(expected[i]));
    }
  }

  @Test
  @DisplayName("14 类映射：四位类别码取前两位；未收录给中文说明")
  void categoryCodeVariants() {
    assertEquals("床位", CategoryMapper.map("0101").name());
    assertTrue(CategoryMapper.map("99").isUnknown());
    assertTrue(CategoryMapper.map("99").note().contains("映射表未收录"));
  }

  // ---------- 内涵三词 ----------

  @Test
  @DisplayName("内涵-1 含：解析一条声明")
  void contentHan() {
    ContentParser.ContentParseResult result = ContentParser.parse("含诊察、门诊病历书写");
    assertEquals(1, result.size());
    assertEquals("含", result.get(0).keyword());
    assertEquals(1, result.count("含"));
  }

  @Test
  @DisplayName("内涵-2 包括：解析一条声明")
  void contentBaokuo() {
    ContentParser.ContentParseResult result = ContentParser.parse("包括静脉穿刺、输液");
    assertEquals(1, result.size());
    assertEquals("包括", result.get(0).keyword());
  }

  @Test
  @DisplayName("内涵-3 不含：不与「含」重复计数")
  void contentBuhan() {
    ContentParser.ContentParseResult result = ContentParser.parse("含血细胞分析，不含其他检验项目");
    assertEquals(2, result.size());
    assertEquals(1, result.count("含"));
    assertEquals(1, result.count("不含"));
  }

  @Test
  @DisplayName("内涵-4 三词共存：顺序与原文一致")
  void contentThreeKeywords() {
    ContentParser.ContentParseResult result = ContentParser.parse("含A；包括B；不含C");
    assertEquals(3, result.size());
    assertEquals(List.of("含", "包括", "不含"),
        result.declarations().stream().map(ContentParser.Declaration::keyword).toList());
  }

  @Test
  @DisplayName("内涵-5 保留原文与字符区间，区间可回指原文")
  void contentRanges() {
    String original = "含血细胞分析，不含其他检验项目";
    ContentParser.ContentParseResult result = ContentParser.parse(original);
    assertEquals(original, result.original());
    for (ContentParser.Declaration declaration : result.declarations()) {
      assertTrue(declaration.start() >= 0 && declaration.end() <= original.length());
      assertTrue(original.substring(declaration.start(), declaration.end())
          .startsWith(declaration.keyword()));
    }
    assertEquals(0, result.get(0).start());
    assertEquals(7, result.get(1).start(), "「不含」应起于下标 7");
  }

  @Test
  @DisplayName("内涵-6 无三词：not_declared")
  void contentNotDeclared() {
    ContentParser.ContentParseResult result = ContentParser.parse("按床日计费");
    assertTrue(result.notDeclared());
    assertEquals(ContentParser.NOT_DECLARED, result.status());
    assertEquals(0, result.size());
  }

  @Test
  @DisplayName("内涵-7 空原文：not_declared 且不抛异常")
  void contentNull() {
    assertTrue(ContentParser.parse(null).notDeclared());
    assertEquals("", ContentParser.parse(null).original());
  }

  @Test
  @DisplayName("内涵-8 尾部标点不计入声明正文")
  void contentTrailingPunctuation() {
    ContentParser.ContentParseResult result = ContentParser.parse("含检查，");
    assertEquals("含检查", result.get(0).text());
    assertTrue(result.get(0).end() < "含检查，".length());
  }
}
