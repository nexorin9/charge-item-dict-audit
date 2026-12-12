package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Verdict;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class GoldMatrixTest {

  private static final Path REPORTS = Paths.get("reports");

  @Test
  void 金标准60例精度召回拒判率达标且报告落盘() throws IOException {
    List<GoldMatrix.Case> cases = GoldMatrix.load(GoldMatrix.defaultCasesPath());
    assertEquals(60, cases.size());
    GoldMatrix.Result result = GoldMatrix.run(cases);
    assertEquals(60, result.rows().size());
    assertEquals(60, result.exactMatches());
    assertTrue(result.missed().isEmpty(), "漏判清单应为空：" + result.missed());
    assertTrue(result.wrong().isEmpty(), "错判清单应为空：" + result.wrong());
    assertTrue(result.shouldRefuse().isEmpty(), "该拒未拒清单应为空：" + result.shouldRefuse());
    assertTrue(result.precision() >= GoldMatrix.PRECISION_GATE);
    assertTrue(result.recall() >= GoldMatrix.RECALL_GATE);
    assertTrue(result.refusalRate() >= GoldMatrix.REFUSAL_GATE);
    assertEquals(12, (int) (result.refusalRate() * 60 + 0.0001));
    assertTrue(result.gatePassed());

    GoldMatrix.writeReports(REPORTS, result);
    String json = Files.readString(REPORTS.resolve("gold-matrix.json"), StandardCharsets.UTF_8);
    String md = Files.readString(REPORTS.resolve("gold-matrix.md"), StandardCharsets.UTF_8);
    String errors = Files.readString(REPORTS.resolve("gold-errors.md"), StandardCharsets.UTF_8);
    assertTrue(json.contains("\"precision\": 1.0000"));
    assertTrue(json.contains("\"recall\": 1.0000"));
    assertTrue(json.contains("\"refusal_rate\": 0.2000"));
    assertTrue(json.contains("确定性离线替身"));
    assertTrue(md.contains("precision"));
    assertTrue(md.contains("recall"));
    assertTrue(md.contains("拒判率"));
    assertTrue(errors.contains("无误判"));

    GoldMatrix.Result second = GoldMatrix.run(GoldMatrix.load(GoldMatrix.defaultCasesPath()));
    assertEquals(GoldMatrix.toJson(result), GoldMatrix.toJson(second), "连续两次对拍须逐条一致");
  }

  @Test
  void 语义结论依据校验在金标准上零缺陷并落报告() throws IOException {
    List<GoldMatrix.Case> cases = GoldMatrix.load(GoldMatrix.defaultCasesPath());
    OfflineDeterministicJudge judge = new OfflineDeterministicJudge();
    List<CandidatePair> pairs = new ArrayList<>();
    List<Judgement> judgements = new ArrayList<>();
    for (GoldMatrix.Case item : cases) {
      pairs.add(item.pair());
      judgements.add(judge.judge(item.pair()));
    }
    SemanticBasisAudit audit = new SemanticBasisAudit();
    SemanticBasisAudit.Result result = audit.audit(pairs, judgements);
    assertEquals(60, result.total());
    assertEquals(48, result.withBasis());
    assertEquals(0, result.removedNoBasis());
    assertEquals(12, result.unknownWithRefusal());
    assertEquals(0, result.unknownWithoutRefusal());
    assertEquals(0, result.basisNotLocated());
    assertTrue(result.defects().isEmpty());
    audit.writeReport(REPORTS.resolve("semantic-basis-audit.md"), result);
    assertTrue(Files.readString(REPORTS.resolve("semantic-basis-audit.md"),
        StandardCharsets.UTF_8).contains("无依据被剔除条数（no_basis）：0"));
  }

  @Test
  void 字面基线与多路召回同场对拍K大于等于1并逐条核验() throws IOException {
    List<GoldMatrix.Case> cases = GoldMatrix.load(GoldMatrix.defaultCasesPath());
    CandidateRecallComparison.Result result = CandidateRecallComparison.compare(cases);
    assertTrue(result.k() >= 1, "K=0 说明模型路径没有增量，需回炉候选生成");
    assertEquals(result.k(), result.gainedCases().size());
    assertEquals(result.k(), result.gainedCaseIds().size());
    for (GoldMatrix.Case item : result.gainedCases()) {
      assertTrue(item.expected() == Verdict.DUPLICATE || item.expected() == Verdict.CONTAINED);
    }
    CandidateRecallComparison.writeReport(CandidateRecallComparison.defaultReportPath(), result);
    String report = Files.readString(CandidateRecallComparison.defaultReportPath(),
        StandardCharsets.UTF_8);
    assertTrue(report.startsWith("K = " + result.k()));
    assertTrue(report.contains("逐条核验"));
    assertTrue(report.contains("数据隔离"));
  }
}
