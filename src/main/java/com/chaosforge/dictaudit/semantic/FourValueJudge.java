package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.config.AppConfig;
import com.chaosforge.dictaudit.errors.ErrorCodes;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 四值判定内核 + 禁答护栏（任务 33）。
 *
 * <p>禁答四种情形一律 unknown 且拒判原因非空：内涵为空、跨统筹区口径冲突、
 * 依据条款缺失、模型响应不可解析/无依据。同批次同一 (code, targetCode, ruleId) 只判一次，
 * 缓存命中计数可核对；批次拒判率低于 0.15 时提示可能过度判定。
 */
public final class FourValueJudge {

  /** 拒判率警戒线：低于该值提示「可能存在过度判定」 */
  public static final double REFUSAL_FLOOR = 0.15;

  private static final String RULE_ID = "R5";

  private final ModelGateway gateway;
  private final RuleSet ruleSet;
  private final String ruleVersion;

  private final Map<String, Judgement> cache = new ConcurrentHashMap<>();
  private final AtomicInteger cacheHits = new AtomicInteger();
  private final AtomicInteger judged = new AtomicInteger();
  private final AtomicInteger refused = new AtomicInteger();

  public FourValueJudge(ModelGateway gateway) {
    this(gateway, RuleSet.builtin());
  }

  public FourValueJudge(ModelGateway gateway, RuleSet ruleSet) {
    this.gateway = Objects.requireNonNull(gateway, "gateway 不能为空");
    this.ruleSet = Objects.requireNonNull(ruleSet, "ruleSet 不能为空");
    this.ruleVersion = ruleSet.version();
  }

  /** 新批次：清空候选级缓存与统计（同一实例跨批不复用结论） */
  public void beginBatch() {
    cache.clear();
    cacheHits.set(0);
    judged.set(0);
    refused.set(0);
  }

  public int cacheHits() { return cacheHits.get(); }
  public int judged() { return judged.get(); }
  public int refused() { return refused.get(); }
  public int cacheSize() { return cache.size(); }

  /** @return 本批次拒判率（unknown 占比），无判定时返回 0 */
  public double refusalRate() {
    return judged.get() == 0 ? 0.0 : (double) refused.get() / judged.get();
  }

  /** @return 拒判率低于门槛时的中文提示，否则空串 */
  public String refusalWarning() {
    if (judged.get() > 0 && refusalRate() < REFUSAL_FLOOR) {
      return "拒判率 " + String.format("%.3f", refusalRate())
          + " 低于门槛 0.15，可能存在过度判定，请人工复核";
    }
    return "";
  }

  /** @return 判定一对候选；命中缓存直接返回同一结论 */
  public Judgement judge(CandidatePair pair) {
    String key = pair.key() + "|" + ruleVersion + "|" + RULE_ID;
    boolean[] created = new boolean[1];
    Judgement result = cache.computeIfAbsent(key, ignored -> {
      created[0] = true;
      return judgeUncached(pair);
    });
    if (!created[0]) {
      cacheHits.incrementAndGet();
    }
    judged.incrementAndGet();
    if (result.verdict() == Verdict.UNKNOWN) {
      refused.incrementAndGet();
    }
    return result;
  }

  /** @return 顺序批量判定 */
  public List<Judgement> judgeAll(List<CandidatePair> pairs) {
    List<Judgement> results = new ArrayList<>(pairs.size());
    for (CandidatePair pair : pairs) {
      results.add(judge(pair));
    }
    return results;
  }

  /** 批次摘要 */
  public BatchSummary summary() {
    return new BatchSummary(judged.get(), refused.get(), cacheHits.get(), refusalRate(),
        refusalWarning(), gateway.name());
  }

  /** 批次摘要值对象 */
  public static final class BatchSummary {
    private final int judged;
    private final int refused;
    private final int cacheHits;
    private final double refusalRate;
    private final String warning;
    private final String gatewayName;

    BatchSummary(int judged, int refused, int cacheHits, double refusalRate,
                 String warning, String gatewayName) {
      this.judged = judged;
      this.refused = refused;
      this.cacheHits = cacheHits;
      this.refusalRate = refusalRate;
      this.warning = warning;
      this.gatewayName = gatewayName;
    }

    public int judged() { return judged; }
    public int refused() { return refused; }
    public int cacheHits() { return cacheHits; }
    public double refusalRate() { return refusalRate; }
    public String warning() { return warning; }
    public String gatewayName() { return gatewayName; }
  }

  /**
   * 并发批量判定：并发数可配（默认 4），超出的排队等待。
   *
   * @param pairs 候选对
   * @param concurrency 并发上限
   * @return 结果 + 队列计数（丢弃计数恒为 0：队列容量按候选数开，不丢弃候选）
   */
  public ConcurrentBatch judgeAllConcurrent(List<CandidatePair> pairs, int concurrency) {
    beginBatch();
    int workers = Math.max(1, Math.min(concurrency, Math.max(1, pairs.size())));
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    List<Future<Judgement>> futures = new ArrayList<>(pairs.size());
    for (CandidatePair pair : pairs) {
      futures.add(pool.submit(() -> judge(pair)));
    }
    List<Judgement> results = new ArrayList<>(pairs.size());
    try {
      for (Future<Judgement> future : futures) {
        results.add(future.get());
      }
    } catch (Exception e) {
      pool.shutdownNow();
      throw new IllegalStateException("并发语义判定失败：" + e.getMessage(), e);
    } finally {
      pool.shutdown();
    }
    return new ConcurrentBatch(results, Math.max(0, pairs.size() - workers), 0, summary());
  }

  /** 并发批次结果 */
  public static final class ConcurrentBatch {
    private final List<Judgement> judgements;
    private final int queued;
    private final int dropped;
    private final BatchSummary summary;

    ConcurrentBatch(List<Judgement> judgements, int queued, int dropped, BatchSummary summary) {
      this.judgements = Collections.unmodifiableList(new ArrayList<>(judgements));
      this.queued = queued;
      this.dropped = dropped;
      this.summary = summary;
    }

    public List<Judgement> judgements() { return judgements; }
    public int queued() { return queued; }
    public int dropped() { return dropped; }
    public BatchSummary summary() { return summary; }
  }

  private Judgement judgeUncached(CandidatePair pair) {
    String emptyContent = emptyContentReason(pair.left(), pair.right());
    if (emptyContent != null) {
      return refuse(pair, emptyContent);
    }
    if (ScopeSupport.conflict(pair.left(), pair.right())) {
      return refuse(pair, "跨统筹区口径冲突：" + ScopeSupport.scopeOf(pair.left())
          + " 与 " + ScopeSupport.scopeOf(pair.right())
          + " 执行口径不同，以目标统筹区为准（spec.md §3 判不了清单）");
    }
    if (ruleSet.get(RULE_ID) == null || ruleSet.get(RULE_ID).basisRef().isEmpty()) {
      return refuse(pair, "依据条款缺失：" + RULE_ID + " 未配置依据文件与条款");
    }
    Judgement fromModel = gateway.judge(pair, ruleVersion);
    if (fromModel.verdict() == Verdict.UNKNOWN) {
      return fromModel.refusalReason().isEmpty()
          ? refuse(pair, "模型响应不可解析：unknown 结论未给出拒判原因") : fromModel;
    }
    if (fromModel.basisClause().isEmpty() || fromModel.basisSources().size() < 2) {
      return refuse(pair, "依据缺失：非 unknown 结论必须带依据条款与两条原文行");
    }
    return fromModel;
  }

  private static String emptyContentReason(ChargeItem left, ChargeItem right) {
    if (left.content() == null || left.content().trim().isEmpty()) {
      return "项目内涵为空：" + left.code() + " 无 content，禁止语义判定";
    }
    if (right.content() == null || right.content().trim().isEmpty()) {
      return "项目内涵为空：" + right.code() + " 无 content，禁止语义判定";
    }
    return null;
  }

  private Judgement refuse(CandidatePair pair, String reason) {
    return Judgement.builder()
        .code(pair.left().code())
        .targetCode(pair.right().code())
        .verdict(Verdict.UNKNOWN)
        .reason("禁答护栏触发，按 unknown 处理")
        .refusalReason(reason)
        .requestId("")
        .rejected(true)
        .ruleVersion(ruleVersion)
        .build();
  }

  /** 供离线判定器复用：构造一条带依据的确定性结论 */
  static Judgement verdict(CandidatePair pair, Verdict verdict, String reason,
                           String basisClause, List<com.chaosforge.dictaudit.model.SourceRef> sources,
                           String refusalReason, String ruleVersion) {
    return Judgement.builder()
        .code(pair.left().code())
        .targetCode(pair.right().code())
        .verdict(verdict)
        .reason(reason)
        .basisClause(basisClause)
        .basisSources(sources)
        .refusalReason(refusalReason)
        .rejected(verdict == Verdict.UNKNOWN)
        .ruleVersion(ruleVersion)
        .build();
  }

  /** 供报告使用：错误码对应中文文案 */
  static String messageOf(String code) {
    return ErrorCodes.message(code);
  }

  /** 配置里的默认并发上限 */
  static int defaultConcurrency() {
    return AppConfig.get().modelConcurrency();
  }
}
