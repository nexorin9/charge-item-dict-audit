package com.chaosforge.dictaudit.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.errors.ErrorCodes;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 错误码单一真源：数据全部来自 ErrorCodes.all()，本类只导出表形状。 */
class ErrorCodeRegistryTest {

  @Test
  @DisplayName("单一真源：条数与文案都与 ErrorCodes.all() 一致")
  void usesErrorCodesAsSingleSource() {
    assertEquals(ErrorCodes.all().size(), ErrorCodeRegistry.all().size());
    assertEquals(ErrorCodes.message("E-DB-SCHEMA"), ErrorCodeRegistry.get("E-DB-SCHEMA").message());
    assertNotNull(ErrorCodeRegistry.get("E-AUDIT-TAMPER"));
    assertTrue(ErrorCodeRegistry.contains("E-DB-SCHEMA"));
    assertFalse(ErrorCodeRegistry.contains("E-不存在"));
    assertNull(ErrorCodeRegistry.get("E-不存在"));
  }

  @Test
  @DisplayName("导出 CSV：表头固定，行数与错误码数一致")
  void exportsCsv(@TempDir Path temp) throws Exception {
    Path out = ErrorCodeRegistry.exportCsv(temp.resolve("reports"));
    assertTrue(Files.exists(out));
    String csv = Files.readString(out);
    assertTrue(csv.startsWith("code,message,action\n"));
    assertTrue(csv.contains("E-DB-SCHEMA"));
    assertTrue(csv.contains("E-AUDIT-TAMPER"));
    assertEquals(ErrorCodeRegistry.all().size() + 1, csv.lines().count());
  }
}
