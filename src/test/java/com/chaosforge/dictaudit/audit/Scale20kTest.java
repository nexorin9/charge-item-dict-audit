package com.chaosforge.dictaudit.audit;

import static com.chaosforge.dictaudit.audit.AuditTestSupport.REPORTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 2 万条规模：耗时 ≤60s、峰值内存 ≤1GB，并落 reports/scale-20k.md。 */
class Scale20kTest {

  @Test
  @DisplayName("2 万条端到端耗时与内存门槛，规模集不参与准确率")
  void scale20kMeetsThresholds() throws Exception {
    AuditRunner.ScaleResult result = AuditRunner.runScale(20000);

    assertEquals(20000, result.itemCount());
    assertTrue(result.totalMillis() <= 60_000,
        "2 万条耗时超标：" + String.format("%.1f", result.totalMillis()) + " ms");
    assertTrue(result.peakMemoryBytes() <= 1024L * 1024 * 1024,
        "峰值内存超标：" + String.format("%.1f", result.peakMemoryMegabytes()) + " MB");
    assertFalse(result.run().findings().isEmpty(), "规模集应产出结论");
    assertEquals(1000, result.run().byRule("R1").size(),
        "构造口径：500 组同码 × 2 行 = 1000 条 R1 结论");

    AuditRunner.writeScaleReport(REPORTS, result);
    String report = Files.readString(REPORTS.resolve("scale-20k.md"), StandardCharsets.UTF_8);
    assertTrue(report.contains("20000"));
    assertTrue(report.contains("端到端耗时（毫秒）"));
    assertTrue(report.contains("峰值内存估算（MB）"));
    assertTrue(report.contains("不参与准确率统计"));
  }
}
