package com.chaosforge.dictaudit.rules;

import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import java.util.Objects;

/**
 * 一条体检结论：判定 + 依据 + 原文锚点。
 *
 * <p>「结论 + 依据 + 原文行」三件套缺一不可——缺依据的结论不进候选表（见 spec.md §3）。
 */
public final class Finding {

  private final String code;
  private final String name;
  private final Verdict verdict;
  private final RuleBasis basis;
  private final SourceRef source;

  public Finding(String code, String name, Verdict verdict, RuleBasis basis, SourceRef source) {
    this.code = Objects.requireNonNull(code, "code 不能为空");
    this.name = Objects.requireNonNull(name, "name 不能为空");
    this.verdict = Objects.requireNonNull(verdict, "verdict 不能为空");
    this.basis = Objects.requireNonNull(basis, "basis 不能为空");
    this.source = Objects.requireNonNull(source, "source 不能为空");
  }

  /** @return 收费项目码 */
  public String code() {
    return code;
  }

  /** @return 项目名称（归一后） */
  public String name() {
    return name;
  }

  /** @return 判定取值 */
  public Verdict verdict() {
    return verdict;
  }

  /** @return 判定依据 */
  public RuleBasis basis() {
    return basis;
  }

  /** @return 原文锚点 */
  public SourceRef source() {
    return source;
  }
}
