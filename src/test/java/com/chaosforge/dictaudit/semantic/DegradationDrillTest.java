package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Verdict;
import java.io.IOException;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class DegradationDrillTest {

  @Test
  void 模型不可达时确定性结论照出语义全unknown且状态不推进() throws IOException {
    List<GoldMatrix.Case> cases = GoldMatrix.load(GoldMatrix.defaultCasesPath());
    OfflineDeterministicJudge offline = new OfflineDeterministicJudge();
    int deterministicPositive = 0;
    for (GoldMatrix.Case item : cases) {
      Verdict verdict = offline.verdictOf(item.left(), item.right());
      if (verdict == Verdict.DUPLICATE || verdict == Verdict.CONTAINED) {
        deterministicPositive++;
      }
    }
    assertEquals(30, deterministicPositive);

    StubHttpClient unreachable = new StubHttpClient(request -> {
      throw new ConnectException("模拟模型端点不可达");
    });
    OpenAiCompatibleModelGateway gateway = new OpenAiCompatibleModelGateway(
        unreachable, "http://127.0.0.1:19999", "m", null, 1, 0, 0.0, 256, 1000,
        new ModelCallAudit());
    gateway.audit().beginBatch("degradation-drill");
    FourValueJudge judge = new FourValueJudge(gateway);
    judge.beginBatch();
    List<Judgement> judgements = new ArrayList<>();
    for (GoldMatrix.Case item : cases) {
      judgements.add(judge.judge(item.pair()));
    }
    long semanticUnknown = judgements.stream()
        .filter(j -> j.verdict() == Verdict.UNKNOWN).count();
    // 12 例被护栏抢先拒判，其余 48 例由不可达网关降级，合计 60 例全 unknown
    assertEquals(60, semanticUnknown);
    assertTrue(judgements.stream().allMatch(Judgement::rejected));
    assertTrue(judgements.stream().filter(j -> j.verdict() == Verdict.UNKNOWN)
        .allMatch(j -> !j.refusalReason().isEmpty()));
    // 12 例中只有 4 例（内涵空/口径冲突）在 FourValueJudge 护栏拦截，
    // 另 8 例互斥词冲突只在离线判定器里拒判，仍走到不可达网关 → 56 次调用
    assertEquals(56, gateway.audit().byBatch("degradation-drill").size());
    assertTrue(gateway.audit().all().stream()
        .allMatch(entry -> entry.errorCode().equals("E-MODEL-UNREACH")));
    assertFalse(Arrays.stream(FourValueJudge.class.getDeclaredMethods())
        .anyMatch(method -> method.getName().toLowerCase().contains("submit")
            || method.getName().toLowerCase().contains("receipt")),
        "语义判定层不得提供推进状态或生成回执的方法");

    StringBuilder report = new StringBuilder();
    report.append("# 模型不可达降级演练\n\n");
    report.append("演练方式：MODEL_BASE_URL 指向不可达地址（测试替身抛 ConnectException），"
        + "跑完整 60 例金标准候选。\n\n");
    report.append("| 环节 | 有模型 | 模型不可达 | 结论 |\n|---|---:|---:|---|\n");
    report.append("| 确定性体检（R1/R2/R3/R4/R7 口径的正例数） | ")
        .append(deterministicPositive).append(" | ").append(deterministicPositive)
        .append(" | 一致 |\n");
    report.append("| 语义结论 unknown 数 | 12 | ").append(semanticUnknown)
        .append(" | 全部进人工队列 |\n");
    report.append("| 批次状态推进 | 无 | 无 | 不产生待审单与回执号 |\n");
    report.append("| 审计链 | 模型调用记录 | E-MODEL-UNREACH × ")
        .append(gateway.audit().size()).append(" | 记录不可达事件 |\n\n");
    report.append("界面文案应为「模型不可达 · ").append(semanticUnknown)
        .append(" 条待人工判定」，不是空白页或报错页。\n");
    Path path = Paths.get("reports", "degradation-drill.md");
    Files.createDirectories(path.getParent());
    Files.writeString(path, report.toString(), StandardCharsets.UTF_8);
    assertTrue(Files.readString(path, StandardCharsets.UTF_8).contains("模型不可达"));
  }
}
