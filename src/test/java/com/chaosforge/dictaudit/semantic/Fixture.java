package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
import java.util.List;

/** semantic 包单测共用的条目构造器 */
final class Fixture {

  private Fixture() {}

  static ChargeItem item(String code, String name, String content) {
    return item(code, name, content, "国家", List.of(), null);
  }

  static ChargeItem item(String code, String name, String content, String scope,
                         List<String> aliases, String category) {
    return ChargeItem.builder()
        .code(code)
        .name(name)
        .aliases(aliases)
        .content(content)
        .categoryCode(category)
        .status(Status.ACTIVE)
        .source(new SourceRef("价表.xlsx", Math.abs(code.hashCode() % 97) + 1,
            scope.isEmpty() ? "v1" : "scope=" + scope, SourceKind.FILE_DROP))
        .build();
  }

  static CandidatePair pair(String leftCode, String leftName, String leftContent,
                            String rightCode, String rightName, String rightContent) {
    return pair(item(leftCode, leftName, leftContent), item(rightCode, rightName, rightContent));
  }

  static CandidatePair pair(ChargeItem left, ChargeItem right) {
    return new CandidatePair(left, right, CandidatePair.channels("test"), 1.0);
  }
}
