package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FourValueJudgeTest {

  /** 测试替身：按脚本返回结论并计数 */
  private static final class ScriptedGateway implements ModelGateway {
    private final List<Verdict> script;
    private int calls;

    ScriptedGateway(Verdict... verdicts) {
      this.script = List.of(verdicts);
    }

    @Override public String name() { return "测试替身"; }

    @Override
    public Judgement judge(CandidatePair pair, String schemaVersion) {
      Verdict verdict = script.get(Math.min(calls, script.size() - 1));
      calls++;
      return Judgement.builder()
          .code(pair.left().code())
          .targetCode(pair.right().code())
          .verdict(verdict)
          .reason("脚本结论")
          .basisClause(verdict == Verdict.UNKNOWN ? "" : "国务院令第735号 第三十八条第（三）项")
          .basisSources(List.of(pair.left().source(), pair.right().source()))
          .refusalReason(verdict == Verdict.UNKNOWN ? "模型判不了" : "")
          .build();
    }

    int calls() { return calls; }
  }

  @Test
  void 四值各有至少一条判定() {
    for (Verdict verdict : Verdict.values()) {
      ScriptedGateway gateway = new ScriptedGateway(verdict);
      FourValueJudge judge = new FourValueJudge(gateway);
      Judgement result = judge.judge(Fixture.pair("1201", "血常规检验", "含全血细胞计数",
          "1202", "血常规检查", "含全血细胞计数"));
      assertEquals(verdict, result.verdict());
      assertEquals("v1", result.ruleVersion());
    }
  }

  @Test
  void 内涵为空与口径冲突一律拒判且原因非空() {
    ScriptedGateway gateway = new ScriptedGateway(Verdict.DUPLICATE);
    FourValueJudge judge = new FourValueJudge(gateway);
    Judgement empty = judge.judge(Fixture.pair("1301", "诊察费", "",
        "1302", "诊察费(普通)", "含普通门诊诊察"));
    assertEquals(Verdict.UNKNOWN, empty.verdict());
    assertTrue(empty.refusalReason().contains("内涵为空"));
    assertTrue(empty.rejected());

    CandidatePair conflict = new CandidatePair(
        Fixture.item("1303", "治疗项目A", "含治疗操作", "江苏省", List.of(), null),
        Fixture.item("1304", "治疗项目A", "含治疗操作但口径不同", "广东省", List.of(), null),
        CandidatePair.channels("test"), 1.0);
    Judgement scope = judge.judge(conflict);
    assertEquals(Verdict.UNKNOWN, scope.verdict());
    assertTrue(scope.refusalReason().contains("跨统筹区口径冲突"));
    assertEquals(0, gateway.calls(), "禁答护栏应在调模型前拦截");
  }

  @Test
  void 依据缺失与响应不可解析一律拒判(@TempDir Path tempDir) throws IOException {
    Path yaml = tempDir.resolve("rule-set.yaml");
    Files.writeString(yaml, "version: v1\n  R1:\n    operator: groupBy(code)\n"
        + "    document: 测试\n    basis_file: 测试.md\n    clause: §1\n"
        + "    basis_text: 测试依据\n", StandardCharsets.UTF_8);
    RuleSet noR5 = RuleSet.load(yaml);
    ScriptedGateway gateway = new ScriptedGateway(Verdict.DUPLICATE);
    FourValueJudge missingBasis = new FourValueJudge(gateway, noR5);
    Judgement noClause = missingBasis.judge(Fixture.pair("1401", "甲", "含甲操作",
        "1402", "乙", "含乙操作"));
    assertEquals(Verdict.UNKNOWN, noClause.verdict());
    assertTrue(noClause.refusalReason().contains("依据条款缺失"));

    // 替身返回的 unknown 没有拒判原因 → 内核补拒判
    ModelGateway emptyRefusal = new ModelGateway() {
      @Override public String name() { return "不可解析替身"; }

      @Override
      public Judgement judge(CandidatePair pair, String schemaVersion) {
        return Judgement.builder().code(pair.left().code()).targetCode(pair.right().code())
            .verdict(Verdict.UNKNOWN).build();
      }
    };
    FourValueJudge unparsable = new FourValueJudge(emptyRefusal);
    Judgement result = unparsable.judge(Fixture.pair("1403", "甲", "含甲操作",
        "1404", "乙", "含乙操作"));
    assertEquals(Verdict.UNKNOWN, result.verdict());
    assertTrue(result.refusalReason().contains("不可解析"));
  }

  @Test
  void 候选级缓存同批只调一次模型且命中计数可核对() {
    ScriptedGateway gateway = new ScriptedGateway(Verdict.DUPLICATE);
    FourValueJudge judge = new FourValueJudge(gateway);
    CandidatePair first = Fixture.pair("1501", "血常规检验", "含全血细胞计数",
        "1502", "血常规检查", "含全血细胞计数");
    CandidatePair duplicate = Fixture.pair("1502", "血常规检查", "含全血细胞计数",
        "1501", "血常规检验", "含全血细胞计数");
    judge.judgeAll(List.of(first, duplicate));
    assertEquals(1, gateway.calls());
    assertEquals(1, judge.cacheHits());
    assertEquals(2, judge.judged());
    Judgement cached = judge.judge(first);
    assertEquals(Verdict.DUPLICATE, cached.verdict());
    assertSame(cached, judge.judge(duplicate));
    assertEquals(1, gateway.calls());
  }

  @Test
  void 拒判率统计与过低提示() {
    FourValueJudge judge = new FourValueJudge(new ScriptedGateway(
        Verdict.DUPLICATE, Verdict.DUPLICATE, Verdict.DUPLICATE,
        Verdict.DUPLICATE, Verdict.DUPLICATE, Verdict.DUPLICATE,
        Verdict.DUPLICATE, Verdict.DUPLICATE, Verdict.DUPLICATE, Verdict.UNKNOWN));
    List<CandidatePair> pairs = new ArrayList<>();
    for (int i = 1; i <= 10; i++) {
      pairs.add(Fixture.pair(String.format("16%02d", i), "项目" + i, "含操作",
          String.format("16%02d", i + 20), "项目" + i + "别称", "含操作"));
    }
    judge.judgeAll(pairs);
    assertEquals(10, judge.judged());
    assertEquals(1, judge.refused());
    assertEquals(0.1, judge.refusalRate(), 1e-9);
    assertTrue(judge.refusalWarning().contains("过度判定"));

    FourValueJudge healthy = new FourValueJudge(new ScriptedGateway(
        Verdict.UNKNOWN, Verdict.UNKNOWN, Verdict.DUPLICATE, Verdict.DUPLICATE,
        Verdict.DUPLICATE, Verdict.DUPLICATE, Verdict.DUPLICATE));
    for (int i = 0; i < 7; i++) {
      healthy.judge(Fixture.pair(String.format("17%02d", i), "项目" + i, "含操作",
          String.format("17%02d", i + 20), "项目" + i + "别称", "含操作"));
    }
    assertTrue(healthy.refusalRate() >= FourValueJudge.REFUSAL_FLOOR);
    assertEquals("", healthy.refusalWarning());
    assertFalse(healthy.summary().warning().contains("过度判定"));
  }
}
