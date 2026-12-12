package com.chaosforge.dictaudit.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceKind;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Status;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ScaleCandidatesTest {

  private static ChargeItem item(int index) {
    return ChargeItem.builder()
        .code(String.format("S%05d", index))
        .name("压测项目" + index)
        .content("含压测操作" + index)
        .status(Status.ACTIVE)
        .source(new SourceRef("scale.xlsx", index + 1, "v1", SourceKind.FILE_DROP))
        .build();
  }

  @Test
  void 三千对规模压测产出吞吐拒判超时与缓存命中() throws IOException {
    List<CandidatePair> pairs = new ArrayList<>();
    for (int i = 0; i < 2900; i++) {
      pairs.add(Fixture.pair(item(i * 2 + 1), item(i * 2 + 2)));
    }
    // 最后 100 对是前面候选的反向重复，用于核对缓存命中（key 与顺序无关）
    for (int i = 0; i < 100; i++) {
      CandidatePair original = pairs.get(i);
      pairs.add(new CandidatePair(original.right(), original.left(),
          CandidatePair.channels("scale"), 1.0));
    }
    assertEquals(3000, pairs.size());

    AtomicInteger calls = new AtomicInteger();
    StubHttpClient client = new StubHttpClient(request -> {
      int index = calls.getAndIncrement();
      if (index % 50 == 0) {
        throw new HttpTimeoutException("模拟超时");
      }
      if (index % 5 == 0) {
        return StubHttpClient.response(200, StubHttpClient.unknownResponse());
      }
      return StubHttpClient.response(200, StubHttpClient.validResponse("duplicate"));
    });
    ModelCallAudit audit = new ModelCallAudit();
    OpenAiCompatibleModelGateway gateway = new OpenAiCompatibleModelGateway(
        client, "http://127.0.0.1:19998", "scale-model", null, 1, 0, 0.0, 256, 10000, audit);
    FourValueJudge judge = new FourValueJudge(gateway);

    long start = System.nanoTime();
    FourValueJudge.ConcurrentBatch batch = judge.judgeAllConcurrent(pairs, 4);
    long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

    assertEquals(3000, batch.judgements().size());
    assertEquals(3000, batch.summary().judged());
    assertEquals(100, batch.summary().cacheHits());
    assertEquals(100, judge.cacheHits());
    assertEquals(2900, client.callCount());
    assertEquals(2900, audit.size());
    long timeouts = audit.all().stream()
        .filter(entry -> entry.errorCode().equals("E-NET-TIMEOUT")).count();
    double refusalRatio = (double) batch.summary().refused() / batch.summary().judged();
    double timeoutRate = (double) timeouts / audit.size();
    double cacheHitRate = (double) batch.summary().cacheHits() / batch.summary().judged();
    double throughput = elapsedMs == 0 ? 0 : 3000.0 / elapsedMs * 60_000.0;
    assertTrue(refusalRatio >= 0.15 && refusalRatio <= 0.45,
        "拒判占比落在 0.15–0.45 之外，需人工复核：" + refusalRatio);
    assertTrue(timeoutRate > 0);
    assertTrue(throughput > 0);
    assertTrue(batch.queued() > 0);
    assertEquals(0, batch.dropped());

    StringBuilder report = new StringBuilder();
    report.append("# 语义规模压测（3000 对候选）\n\n");
    report.append("- 候选对：3000（其中 100 对为反向重复，用于缓存命中核对）\n");
    report.append("- 并发上限：4（配置 MODEL_CONCURRENCY，默认 4）；排队 ")
        .append(batch.queued()).append(" 对；丢弃 ").append(batch.dropped()).append(" 对\n");
    report.append("- 总耗时：").append(elapsedMs).append(" ms\n");
    report.append("- 吞吐：").append(String.format("%.1f", throughput)).append(" 对/分钟\n");
    report.append("- 拒判占比：").append(String.format("%.4f", refusalRatio)).append('\n');
    report.append("- 超时率：").append(String.format("%.4f", timeoutRate)).append('\n');
    report.append("- 缓存命中率：").append(String.format("%.4f", cacheHitRate)).append('\n');
    report.append("- 模型调用数：").append(client.callCount()).append("；缓存命中 ")
        .append(batch.summary().cacheHits()).append(" 次\n\n");
    report.append("注：模型响应由测试替身提供，吞吐数字反映链路与缓存开销，不代表真实端点性能。\n\n");
    report.append("## 数据隔离声明\n\n");
    report.append("本报告使用合成压测数据，只用于吞吐 / 拒判占比 / 超时率 / 缓存命中率观测，"
        + "不参与 precision / recall 计算；准确率只认 tests/gold/cases.jsonl。\n");
    Path path = Paths.get("reports", "scale-candidates.md");
    Files.createDirectories(path.getParent());
    Files.writeString(path, report.toString(), StandardCharsets.UTF_8);
    assertTrue(Files.readString(path, StandardCharsets.UTF_8).contains("数据隔离声明"));
  }
}
