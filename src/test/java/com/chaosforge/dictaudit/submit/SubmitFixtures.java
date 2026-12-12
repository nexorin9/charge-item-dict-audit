package com.chaosforge.dictaudit.submit;

import com.chaosforge.dictaudit.model.Action;
import com.chaosforge.dictaudit.model.Selection;
import com.chaosforge.dictaudit.rules.Finding;
import com.chaosforge.dictaudit.rules.RuleBasis;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import java.time.Instant;

/** 写回测试的公共夹具：一条已人工勾选的结论与一张待提交调整单。 */
final class SubmitFixtures {

  static final Instant CHECKED_AT = Instant.parse("2026-01-01T00:00:00Z");
  static final String OPERATOR = "王会计";

  private SubmitFixtures() {}

  static ChangeOrderBuilder.Decision decision(String code, Action action, String targetCode) {
    return new ChangeOrderBuilder.Decision("CHG-" + code, code, codeKeep(code, action), action,
        targetCode, "R1", "医保基金条例第735号第三十八条第（三）项：重复收费、分解项目收费",
        "价表-2024.xlsx", 12);
  }

  private static String codeKeep(String code, Action action) {
    return action == Action.MERGE ? code : null;
  }

  static ChangeOrder checked(String batchId, String code, Action action, String targetCode) {
    return ChangeOrderBuilder.build(batchId, decision(code, action, targetCode),
        new Selection(code, true, OPERATOR, CHECKED_AT));
  }

  static ChangeOrder draft(String batchId, String code, Action action, String targetCode) {
    return ChangeOrderBuilder.buildDraft(batchId, decision(code, action, targetCode));
  }

  /** 带依据的体检结论，用于验证 Decision.fromFinding 的字段映射。 */
  static Finding finding(String code) {
    return new Finding(code, "一般诊察费", Verdict.DUPLICATE,
        new RuleBasis("R1", "医保违规负面清单 §3.3", "依据条款原文：重复收费、分解项目收费"),
        new SourceRef("价表-2024.xlsx", 12, "2024年版", SourceKind.FILE_DROP));
  }
}
