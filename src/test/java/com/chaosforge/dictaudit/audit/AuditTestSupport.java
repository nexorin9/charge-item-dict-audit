package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
import java.nio.file.Path;
import java.nio.file.Paths;

/** 体检内核单测的公共夹具。 */
final class AuditTestSupport {

  static final Path BOUNDARY = Paths.get("tests/cases/audit-boundary.jsonl");
  static final Path REPORTS = Paths.get("reports");
  static final Path SAMPLE = Paths.get("tests/samples/price_table_sample.xlsx");

  private AuditTestSupport() {}

  static ChargeItem item(String code, String parent, int row) {
    return item(code, parent, row, Status.ACTIVE, "01", "010000001", "含检查");
  }

  static ChargeItem item(String code, String parent, int row, Status status,
      String category, String official, String content) {
    return ChargeItem.builder()
        .code(code)
        .name("项目" + code)
        .parentCode(parent)
        .categoryCode(category)
        .officialCode(official)
        .content(content)
        .status(status)
        .source(new SourceRef("price_table_sample.xlsx", row, "2024年版", SourceKind.FILE_DROP))
        .build();
  }

  static ChargeItem sourceItem(String code, String parent, int row, String sourceFile) {
    return ChargeItem.builder()
        .code(code)
        .name("项目" + code)
        .parentCode(parent)
        .status(Status.ACTIVE)
        .source(new SourceRef(sourceFile, row, "2024年版", SourceKind.FILE_DROP))
        .build();
  }
}
