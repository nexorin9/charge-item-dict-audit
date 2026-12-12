package com.chaosforge.dictaudit.rules;

import java.util.Objects;

/** 规则集里的一条规则定义：id / 算子 / 依据 / 版本 / 可判定性 / 是否经验推断。 */
public final class RuleDefinition {
  private final String id;
  private final String operator;
  private final String basisFile;
  private final String basisDocument;
  private final String basisClause;
  private final String basisText;
  private final boolean empirical;
  private final String version;

  public RuleDefinition(String id, String operator, String basisFile, String basisDocument,
                        String basisClause, String basisText, boolean empirical, String version) {
    this.id = Objects.requireNonNull(id, "id 不能为空");
    this.operator = operator == null ? "" : operator;
    this.basisFile = basisFile == null ? "" : basisFile;
    this.basisDocument = basisDocument == null ? "" : basisDocument;
    this.basisClause = basisClause == null ? "" : basisClause;
    this.basisText = basisText == null ? "" : basisText;
    this.empirical = empirical;
    this.version = version == null ? "v1" : version;
  }

  public String id() { return id; }
  public String operator() { return operator; }
  public String basisFile() { return basisFile; }
  public String basisDocument() { return basisDocument; }
  public String basisClause() { return basisClause; }
  public String basisText() { return basisText; }
  public boolean empirical() { return empirical; }
  public String version() { return version; }

  /** @return 完整依据定位（文件 + 文号 + 条款） */
  public String basisRef() {
    StringBuilder sb = new StringBuilder();
    if (!basisDocument.isEmpty()) { sb.append(basisDocument); }
    if (!basisFile.isEmpty()) { if (sb.length() > 0) sb.append("；"); sb.append(basisFile); }
    if (!basisClause.isEmpty()) { if (sb.length() > 0) sb.append(" "); sb.append(basisClause); }
    return sb.toString();
  }

  public RuleBasis toBasis() {
    return new RuleBasis(id, basisRef(), basisText, empirical);
  }

  /** @return 依据是否齐备（经验推断项豁免 basisText，但须显式标注） */
  public boolean hasBasis() { return empirical || (!basisRef().isEmpty() && !basisText.isEmpty()); }
}
