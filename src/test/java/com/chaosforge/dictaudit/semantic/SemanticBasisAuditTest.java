package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SemanticBasisAuditTest {

  @TempDir Path tempDir;
  private SemanticBasisAudit audit;

  @BeforeEach
  void prepareCorpus() throws IOException {
    Path rules = tempDir.resolve("domain/rules/医保违规负面清单.md");
    Path regulation = tempDir.resolve(
        "domain/corpus/regulation/regulation_735_医疗保障基金使用监督管理条例.txt");
    Files.createDirectories(rules.getParent());
    Files.createDirectories(regulation.getParent());
    Files.writeString(rules, "### 3.3 重复收费 / 分解项目收费\n- 重复收费：已收取某诊疗项目费用。\n",
        StandardCharsets.UTF_8);
    Files.writeString(regulation, "第三十八条 定点医药机构有下列情形之一的...\n",
        StandardCharsets.UTF_8);
    audit = new SemanticBasisAudit(tempDir);
  }

  private static SourceRef source(String file, int row) {
    return new SourceRef(file, row, "v1", SourceKind.FILE_DROP);
  }

  private static Judgement judgement(String code, Verdict verdict, String clause,
                                     List<SourceRef> sources, String refusal) {
    return Judgement.builder().code(code).targetCode("T_" + code).verdict(verdict)
        .basisClause(clause).basisSources(sources).refusalReason(refusal).build();
  }

  @Test
  void 四类缺陷分别被识别且合规结论通过() throws IOException {
    String goodClause = "国务院令第735号 第三十八条第（三）项；domain/rules/医保违规负面清单.md §3.3";
    List<Judgement> judgements = List.of(
        judgement("G1", Verdict.DUPLICATE, goodClause,
            List.of(source("a.xlsx", 1), source("b.xlsx", 2)), ""),
        judgement("G2", Verdict.CONTAINED, "",
            List.of(source("a.xlsx", 3), source("b.xlsx", 4)), ""),
        judgement("G3", Verdict.UNRELATED, goodClause,
            List.of(source("a.xlsx", 5)), ""),
        judgement("G4", Verdict.UNKNOWN, goodClause,
            List.of(source("a.xlsx", 6), source("b.xlsx", 7)), ""),
        judgement("G5", Verdict.DUPLICATE, "某内部文件 §9",
            List.of(source("a.xlsx", 8), source("b.xlsx", 9)), ""));
    SemanticBasisAudit.Result result = audit.audit(null, judgements);
    assertEquals(5, result.total());
    // G1 合规；G5 依据条款齐全但语料定位不到，仍算「带依据」，另在定位项里记缺陷
    assertEquals(2, result.withBasis());
    assertEquals(2, result.removedNoBasis());
    assertEquals(0, result.unknownWithRefusal());
    assertEquals(1, result.unknownWithoutRefusal());
    assertEquals(3, result.basisLocated());
    assertEquals(1, result.basisNotLocated());
    assertTrue(result.defects().stream().anyMatch(d -> d.reason().contains("缺依据条款")));
    assertTrue(result.defects().stream().anyMatch(d -> d.reason().contains("两条原文行")));
    assertTrue(result.defects().stream().anyMatch(d -> d.reason().contains("拒判原因")));
    assertTrue(result.defects().stream().anyMatch(d -> d.reason().contains("定位不到")));

    Path report = tempDir.resolve("reports/semantic-basis-audit.md");
    audit.writeReport(report, result);
    String text = Files.readString(report, StandardCharsets.UTF_8);
    assertTrue(text.contains("无依据被剔除条数（no_basis）：2"));
    assertTrue(text.contains("unknown 但无拒判原因（流程缺陷）：1"));
  }

  @Test
  void unknown带拒判原因时统计入分布且不计错判() {
    SemanticBasisAudit.Result result = audit.audit(null, List.of(
        judgement("U1", Verdict.UNKNOWN, "",
            List.of(source("a.xlsx", 1), source("b.xlsx", 2)), "内涵为空，禁止语义判定"),
        judgement("U2", Verdict.UNKNOWN, "",
            List.of(source("a.xlsx", 3), source("b.xlsx", 4)), "跨统筹区口径冲突")));
    assertEquals(2, result.unknownWithRefusal());
    assertEquals(0, result.unknownWithoutRefusal());
    assertEquals(0, result.removedNoBasis());
    assertEquals(2, result.refusalReasons().size());
  }
}
