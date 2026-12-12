package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ModelCallAuditTest {

  @Test
  void 三种反查都能定位同一条记录() {
    ModelCallAudit audit = new ModelCallAudit();
    audit.beginBatch("batch-2026-01");
    ModelCallAudit.Entry entry = audit.record("req-001", "m1", "http://localhost:1",
        "{\"input\":1}", "{\"output\":2}", 123, 1, true, "A001|B001", "E-MODEL-SCHEMA", 200);
    assertNotNull(audit.byRequestId("req-001"));
    assertEquals(entry, audit.byRequestId("req-001"));
    assertEquals(1, audit.byCode("A001").size());
    assertEquals(1, audit.byCode("B001").size());
    assertEquals(1, audit.byBatch("batch-2026-01").size());
    assertEquals(0, audit.byBatch("other").size());
    assertEquals(ModelCallAudit.Entry.columns().size(), entry.values().size());
    assertTrue(entry.toJson().contains("\"request_id\":\"req-001\""));
    assertTrue(audit.toJsonLines().contains("batch-2026-01"));
  }

  @Test
  void 输入哈希稳定且不同输入变化() {
    String first = ModelCallAudit.sha256("{\"a\":1}");
    assertEquals(first, ModelCallAudit.sha256("{\"a\":1}"));
    assertNotEquals(first, ModelCallAudit.sha256("{\"a\":2}"));
    ModelCallAudit audit = new ModelCallAudit();
    ModelCallAudit.Entry a = audit.record("r1", "m", "u", "same", "out", 1, 0, false,
        "A|B", "", 200);
    ModelCallAudit.Entry b = audit.record("r2", "m", "u", "same", "out", 1, 0, false,
        "A|B", "", 200);
    assertEquals(a.inputHash(), b.inputHash());
    assertEquals(64, a.inputHash().length());
  }

  @Test
  void 审计表列名无患者可识别字段() {
    ModelCallAudit audit = new ModelCallAudit();
    assertTrue(audit.patientIdentifierColumns().isEmpty(),
        "审计表出现患者可识别列：" + audit.patientIdentifierColumns());
    for (String column : audit.columns()) {
      assertFalse(column.toLowerCase().contains("patient"));
      assertFalse(column.toLowerCase().contains("phone"));
      assertFalse(column.contains("姓名"));
      assertFalse(column.contains("身份证"));
    }
    assertFalse(audit.toJsonLines().contains("患者姓名"));
  }
}
