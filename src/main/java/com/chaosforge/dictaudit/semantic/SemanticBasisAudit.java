package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 语义结论依据一致性校验（任务 41）：非 unknown 必带依据条款 + 两条原文行，
 * unknown 必带拒判原因，依据原文须能在 domain 语料定位；缺陷一律 no_basis 剔除。
 */
public final class SemanticBasisAudit {

  private final Path corpusRoot;

  public SemanticBasisAudit() {
    this(resolveCorpusRoot());
  }

  /** 测试可注入临时语料根目录 */
  public SemanticBasisAudit(Path corpusRoot) {
    this.corpusRoot = corpusRoot;
  }

  private static Path resolveCorpusRoot() {
    Path start = Paths.get("").toAbsolutePath();
    for (Path current = start; current != null; current = current.getParent()) {
      Path candidate = current.resolve("domain");
      if (Files.isDirectory(candidate.resolve("rules"))) {
        return candidate;
      }
      Path sibling = current.getParent() == null ? null : current.getParent().resolve("domain");
      if (sibling != null && Files.isDirectory(sibling.resolve("rules"))) {
        return sibling;
      }
    }
    return Paths.get("domain");
  }

  /** @return 当前使用的语料根目录 */
  public Path corpusRoot() {
    return corpusRoot;
  }

  /** 一条缺陷记录 */
  public static final class Defect {
    private final String code;
    private final String targetCode;
    private final String reason;

    Defect(String code, String targetCode, String reason) {
      this.code = code;
      this.targetCode = targetCode;
      this.reason = reason;
    }

    public String code() { return code; }
    public String targetCode() { return targetCode; }
    public String reason() { return reason; }
  }

  /** 校验结果 */
  public static final class Result {
    private final int total;
    private final int withBasis;
    private final int removedNoBasis;
    private final int unknownWithRefusal;
    private final int unknownWithoutRefusal;
    private final int basisLocated;
    private final int basisNotLocated;
    private final List<Defect> defects;
    private final Map<String, Integer> refusalReasons;

    Result(int total, int withBasis, int removedNoBasis, int unknownWithRefusal,
           int unknownWithoutRefusal, int basisLocated, int basisNotLocated,
           List<Defect> defects, Map<String, Integer> refusalReasons) {
      this.total = total;
      this.withBasis = withBasis;
      this.removedNoBasis = removedNoBasis;
      this.unknownWithRefusal = unknownWithRefusal;
      this.unknownWithoutRefusal = unknownWithoutRefusal;
      this.basisLocated = basisLocated;
      this.basisNotLocated = basisNotLocated;
      this.defects = Collections.unmodifiableList(new ArrayList<>(defects));
      this.refusalReasons = Collections.unmodifiableMap(new LinkedHashMap<>(refusalReasons));
    }

    public int total() { return total; }
    public int withBasis() { return withBasis; }
    public int removedNoBasis() { return removedNoBasis; }
    public int unknownWithRefusal() { return unknownWithRefusal; }
    public int unknownWithoutRefusal() { return unknownWithoutRefusal; }
    public int basisLocated() { return basisLocated; }
    public int basisNotLocated() { return basisNotLocated; }
    public List<Defect> defects() { return defects; }
    public Map<String, Integer> refusalReasons() { return refusalReasons; }
  }

  /**
   * @param pairs 候选对（可为 null，此时仅按结论里的 code 记录）
   * @param judgements 语义结论
   * @return 校验结果
   */
  public Result audit(List<CandidatePair> pairs, List<Judgement> judgements) {
    Map<String, CandidatePair> byKey = new LinkedHashMap<>();
    if (pairs != null) {
      for (CandidatePair pair : pairs) {
        byKey.put(pair.left().code() + "|" + pair.right().code(), pair);
      }
    }
    int withBasis = 0;
    int removed = 0;
    int unknownWith = 0;
    int unknownWithout = 0;
    int located = 0;
    int notLocated = 0;
    List<Defect> defects = new ArrayList<>();
    Map<String, Integer> reasons = new LinkedHashMap<>();

    for (Judgement judgement : judgements) {
      String code = judgement.code();
      String target = judgement.targetCode();
      CandidatePair pair = byKey.get(code + "|" + target);
      boolean unknown = judgement.verdict() == Verdict.UNKNOWN;
      if (unknown) {
        if (judgement.refusalReason() == null || judgement.refusalReason().trim().isEmpty()) {
          unknownWithout++;
          defects.add(new Defect(code, target, "unknown 结论无拒判原因（流程缺陷）"));
        } else {
          unknownWith++;
          String key = judgement.refusalReason();
          if (key.length() > 40) {
            key = key.substring(0, 40);
          }
          reasons.merge(key, 1, Integer::sum);
        }
      } else {
        boolean clauseOk = judgement.basisClause() != null
            && !judgement.basisClause().trim().isEmpty();
        boolean rowsOk = hasTwoDistinctRows(judgement, pair);
        if (!clauseOk || !rowsOk) {
          removed++;
          defects.add(new Defect(code, target,
              "no_basis：" + (!clauseOk ? "缺依据条款" : "")
                  + (!rowsOk ? "缺两条原文行（source_file/source_row）" : "")));
        } else {
          withBasis++;
        }
      }
      if (judgement.basisClause() != null && !judgement.basisClause().trim().isEmpty()) {
        if (locatable(judgement.basisClause())) {
          located++;
        } else {
          notLocated++;
          defects.add(new Defect(code, target, "依据条款在 domain 语料中定位不到"));
        }
      }
    }
    return new Result(judgements.size(), withBasis, removed, unknownWith, unknownWithout,
        located, notLocated, defects, reasons);
  }

  private static boolean hasTwoDistinctRows(Judgement judgement, CandidatePair pair) {
    List<SourceRef> sources = new ArrayList<>(judgement.basisSources());
    if (pair != null) {
      if (pair.left().source() != null) {
        sources.add(pair.left().source());
      }
      if (pair.right().source() != null) {
        sources.add(pair.right().source());
      }
    }
    Set<String> distinct = new java.util.LinkedHashSet<>();
    for (SourceRef source : sources) {
      if (source != null && !source.sourceFile().isEmpty() && source.sourceRow() >= 1) {
        distinct.add(source.sourceFile() + ":" + source.sourceRow());
      }
    }
    return distinct.size() >= 2;
  }

  /** @return 依据条款能否在语料中定位到对应文件与关键词 */
  boolean locatable(String clause) {
    if (clause == null || clause.isEmpty()) {
      return false;
    }
    boolean regulation = clause.contains("735") || clause.contains("第三十八条");
    boolean negativeList = clause.contains("负面清单") || clause.contains("3.3");
    if (!regulation && !negativeList) {
      return false;
    }
    boolean ok = true;
    if (regulation) {
      ok &= contains(resolve("domain/corpus/regulation/regulation_735_医疗保障基金使用监督管理条例.txt"),
          "第三十八条")
          || contains(resolve("domain/corpus/regulation/regulation_735_医疗保障基金使用监督管理条例.html"),
          "第三十八条");
    }
    if (negativeList) {
      ok &= contains(resolve("domain/rules/医保违规负面清单.md"), "重复收费");
    }
    return ok;
  }

  private Path resolve(String relative) {
    // corpusRoot 有两种形态：指向 domain 自身，或指向 domain 的父目录（测试注入）
    if (corpusRoot.getFileName() != null
        && "domain".equals(corpusRoot.getFileName().toString())
        && relative.startsWith("domain/")) {
      return corpusRoot.resolve(relative.substring("domain/".length()));
    }
    return corpusRoot.resolve(relative);
  }

  private static boolean contains(Path path, String keyword) {
    if (!Files.isRegularFile(path)) {
      return false;
    }
    try {
      String text = Files.readString(path, StandardCharsets.UTF_8);
      return text.contains(keyword);
    } catch (IOException e) {
      return false;
    }
  }

  /** @return Markdown 报告文本 */
  public static String renderReport(Result result, Path corpusRoot) {
    StringBuilder sb = new StringBuilder();
    sb.append("# 语义结论依据一致性检查\n\n");
    sb.append("- 语料根目录：").append(corpusRoot).append('\n');
    sb.append("- 语义结论条数：").append(result.total()).append('\n');
    sb.append("- 带完整依据条数：").append(result.withBasis()).append('\n');
    sb.append("- 无依据被剔除条数（no_basis）：").append(result.removedNoBasis()).append('\n');
    sb.append("- unknown 且带拒判原因：").append(result.unknownWithRefusal()).append('\n');
    sb.append("- unknown 但无拒判原因（流程缺陷）：").append(result.unknownWithoutRefusal()).append('\n');
    sb.append("- 依据可在语料定位：").append(result.basisLocated()).append('\n');
    sb.append("- 依据定位不到：").append(result.basisNotLocated()).append('\n');
    sb.append("\n## 拒判原因分布\n\n");
    if (result.refusalReasons().isEmpty()) {
      sb.append("（无）\n");
    }
    for (Map.Entry<String, Integer> entry : result.refusalReasons().entrySet()) {
      sb.append("- ").append(entry.getKey()).append("：").append(entry.getValue()).append('\n');
    }
    sb.append("\n## 缺陷清单\n\n");
    if (result.defects().isEmpty()) {
      sb.append("无缺陷。\n");
    }
    for (Defect defect : result.defects()) {
      sb.append("- ").append(defect.code()).append(" / ").append(defect.targetCode())
          .append("：").append(defect.reason()).append('\n');
    }
    return sb.toString();
  }

  /** 写出 reports/semantic-basis-audit.md */
  public void writeReport(Path reportPath, Result result) throws IOException {
    Path parent = reportPath.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    Files.writeString(reportPath, renderReport(result, corpusRoot), StandardCharsets.UTF_8);
  }
}
