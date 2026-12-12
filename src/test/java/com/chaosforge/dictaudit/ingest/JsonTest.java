package com.chaosforge.dictaudit.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 轻量 JSON 解析器的边界测试（取数接口报文形状）。 */
class JsonTest {

  @Test
  @DisplayName("对象 / 数组 / 数字 / 布尔 / null 基本解析")
  void parsesBasicTypes() {
    Map<String, Object> root = Json.object(Json.parse(
        "{\"code\":0,\"items\":[{\"code\":\"010101001\"}],\"total\":12,\"ok\":true,\"x\":null}"));
    assertEquals(BigDecimal.ZERO, Json.number(root.get("code")));
    assertEquals(1, Json.array(root.get("items")).size());
    assertEquals(BigDecimal.valueOf(12), Json.number(root.get("total")));
    assertEquals(Boolean.TRUE, root.get("ok"));
    assertNull(root.get("x"));
    Map<String, Object> first = Json.object(Json.array(root.get("items")).get(0));
    assertEquals("010101001", Json.string(first.get("code")));
  }

  @Test
  @DisplayName("字符串转义与 Unicode 转义：生僻字与引号不丢")
  void parsesEscapes() {
    // Java 源里的 "\\u9f8a" 是字面反斜杠 u 9f8a，交给 JSON 解析器解码为「龘」
    String text = "{\"name\":\"龘\\u9f8a \\\"收费\\\"\"}";
    Map<String, Object> root = Json.object(Json.parse(text));
    assertTrue(Json.string(root.get("name")).contains("龘"));
    assertTrue(Json.string(root.get("name")).contains("\"收费\""));
  }

  @Test
  @DisplayName("格式错误：抛中文错误并指出字符位置")
  void malformedInput() {
    IllegalArgumentException error =
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"items\":[}"));
    assertTrue(error.getMessage().contains("JSON 解析失败"));
  }

  @Test
  @DisplayName("类型不符不静默兜底：数组当对象读要报错")
  void typeMismatch() {
    assertThrows(IllegalArgumentException.class, () -> Json.object(List.of(1, 2)));
    assertThrows(IllegalArgumentException.class, () -> Json.array("not array"));
  }
}
