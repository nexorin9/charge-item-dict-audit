package com.chaosforge.dictaudit.io;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 名称归一：去空白、全半角折叠、标点归一。 */
class NameNormalizerTest {

  @Test
  @DisplayName("去空白：半角空格与全角空格都去掉")
  void removesWhitespace() {
    assertEquals("一般诊察费", NameNormalizer.normalize(" 一般 诊察费 "));
    assertEquals("一般诊察费", NameNormalizer.normalize("一般　诊察费"));
  }

  @Test
  @DisplayName("全半角折叠：全角数字与字母折成半角")
  void foldsFullWidth() {
    assertEquals("CT检查", NameNormalizer.normalize("ＣＴ检查"));
    assertEquals("项目A1", NameNormalizer.normalize("项目Ａ１"));
  }

  @Test
  @DisplayName("标点归一：中文标点折成半角")
  void foldsPunctuation() {
    assertEquals("采血,常规", NameNormalizer.normalize("采血，常规"));
    assertEquals("普通门诊(夜间)", NameNormalizer.normalize("普通门诊（夜间）"));
  }

  @Test
  @DisplayName("括号内限定保留：两个不同项目不因归一而混成一条")
  void keepsBracketedQualifier() {
    assertEquals(
        "一般诊察费(普通门诊)",
        NameNormalizer.normalize("一般诊察费（普通门诊）"),
        "括号内是限定条件，剥掉会把两件不同的事混成一件");
  }

  @Test
  @DisplayName("生僻字：归一不动它")
  void keepsRareCharacters() {
    assertEquals("龘靐动态心电监测", NameNormalizer.normalize("龘靐 动态心电监测"));
    assertEquals("𬭸苗医体质辨识", NameNormalizer.normalize("𬭸苗医体质辨识"));
  }

  @Test
  @DisplayName("空值：返回空串而不是抛异常")
  void handlesNull() {
    assertEquals("", NameNormalizer.normalize(null));
    assertEquals("", NameNormalizer.normalize("   "));
  }
}
