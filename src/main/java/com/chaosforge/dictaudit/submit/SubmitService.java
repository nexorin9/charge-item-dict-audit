package com.chaosforge.dictaudit.submit;

import com.chaosforge.dictaudit.model.ReviewStatus;
import com.chaosforge.dictaudit.persist.BatchStage;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 写回编排：逐条提交、单条失败不拖垮整批、死信记账、幂等重放、断点续跑钩子。
 *
 * <p>阶段状态用简单的 {@code batchStages} 存/取（由状态库侧持久化并注入恢复）；
 * 回执按幂等键本地记忆，重启恢复后同键条目直接跳过，不产生第二张单。
 */
public final class SubmitService {

  private final OutboundClient client;
  private final SelectionService selections;
  private final DeadLetterQueue deadLetters;
  private final AuditSink audit;

  /** 断点续跑钩子：batchId → 最后完成的阶段名。 */
  private final Map<String, String> batchStages = new ConcurrentHashMap<>();
  /** 已受理回执：幂等键 → 回执（可由状态库侧恢复）。 */
  private final Map<String, Receipt> accepted = new ConcurrentHashMap<>();

  public SubmitService(OutboundClient client, SelectionService selections,
                       DeadLetterQueue deadLetters) {
    this(client, selections, deadLetters, AuditSink.NOOP);
  }

  public SubmitService(OutboundClient client, SelectionService selections,
                       DeadLetterQueue deadLetters, AuditSink audit) {
    this.client = Objects.requireNonNull(client, "client 不能为空");
    this.selections = Objects.requireNonNull(selections, "selections 不能为空");
    this.deadLetters = Objects.requireNonNull(deadLetters, "deadLetters 不能为空");
    this.audit = Objects.requireNonNull(audit, "audit 不能为空");
  }

  /** 记录批次阶段（取数 → 归一 → 体检 → 语义 → 勾选 → 提交）。 */
  public void setStage(String batchId, BatchStage stage) {
    Objects.requireNonNull(batchId, "batchId 不能为空");
    Objects.requireNonNull(stage, "stage 不能为空");
    batchStages.put(batchId, stage.name());
  }

  /** @return 批次已记录的阶段名，未记录返回 null */
  public String stageOf(String batchId) {
    return batchStages.get(batchId);
  }

  /** @return 批次恢复点；未记录返回 null */
  public BatchStage resumeStage(String batchId) {
    String stage = batchStages.get(batchId);
    return stage == null ? null : BatchStage.valueOf(stage);
  }

  /** 从状态库恢复已受理回执：同键条目在续跑时直接跳过。 */
  public void restoreReceipt(String idempotencyKey, Receipt receipt) {
    if (idempotencyKey == null || receipt == null) {
      throw new IllegalArgumentException("恢复回执需要幂等键与回执，不得传空");
    }
    accepted.put(idempotencyKey, receipt);
    deadLetters.markSucceeded(idempotencyKey, receipt);
  }

  /** @return 已受理回执快照（幂等键 → 回执） */
  public Map<String, Receipt> receipts() {
    return Collections.unmodifiableMap(new LinkedHashMap<>(accepted));
  }

  /** 批次摘要。 */
  public static final class BatchSummary {
    private final int total;
    private final int success;
    private final int deadLetters;
    private final int skipped;
    private final Map<String, Integer> errorCounts;
    private final Map<String, Receipt> receipts;

    private BatchSummary(int total, int success, int deadLetters, int skipped,
                         Map<String, Integer> errorCounts, Map<String, Receipt> receipts) {
      this.total = total;
      this.success = success;
      this.deadLetters = deadLetters;
      this.skipped = skipped;
      this.errorCounts = Collections.unmodifiableMap(new LinkedHashMap<>(errorCounts));
      this.receipts = Collections.unmodifiableMap(new LinkedHashMap<>(receipts));
    }

    public int total() { return total; }
    public int success() { return success; }
    public int deadLetters() { return deadLetters; }
    public int skipped() { return skipped; }
    public Map<String, Integer> errorCounts() { return errorCounts; }
    public Map<String, Receipt> receipts() { return receipts; }
  }

  /**
   * 逐条提交一批调整单。
   *
   * <p>单条失败只记死信/错误码，不影响同批其他条目；认证类错误立即停止本批且不推进状态；
   * 同幂等键已受理的条目在续跑时跳过（不重跑已确认结论）。
   */
  public BatchSummary submitBatch(String batchId, List<ChangeOrder> orders) {
    Objects.requireNonNull(batchId, "batchId 不能为空");
    Objects.requireNonNull(orders, "orders 不能为空");
    setStage(batchId, BatchStage.SUBMIT);

    int success = 0;
    int deadLetterCount = 0;
    int skipped = 0;
    boolean authStopped = false;
    Map<String, Integer> errorCounts = new LinkedHashMap<>();

    for (ChangeOrder order : orders) {
      if (!order.operatorConfirmed()) {
        count(errorCounts, "E-SUBMIT-UNCONFIRMED");
        audit.append("SUBMIT_FAIL", order.code(),
            "E-SUBMIT-UNCONFIRMED：未勾选，提交被拒，未发出请求");
        continue;
      }
      String key = OutboundClient.idempotencyKey(order);
      if (accepted.containsKey(key) || deadLetters.hasSucceeded(key)) {
        skipped++;
        audit.append("SKIP", order.code(), "幂等键 " + key + " 已受理，断点续跑跳过，不重跑已确认结论");
        continue;
      }

      Instant now = Instant.now();
      try {
        Receipt receipt = client.submit(order.withConfirmation(true, now));
        accepted.put(key, receipt);
        deadLetters.markSucceeded(key, receipt);
        selections.markSubmitted(order.code());
        success++;
        audit.append("SUBMIT_OK", order.code(),
            "回执 " + receipt.receiptNo() + " 状态 " + receipt.status()
                + " 幂等键 " + key + " → " + ReviewStatus.PENDING_REVIEW.code());
      } catch (OutboundClient.SubmitException e) {
        count(errorCounts, e.errorCode());
        SubmitErrorMatrix.Outcome outcome = e.outcome();
        if (outcome.stopBatch()) {
          authStopped = true;
          audit.append("AUTH_STOP", batchId,
              e.errorCode() + "：" + e.getMessage() + "；停止本批，未提交条目不推进状态");
          break;
        }
        deadLetters.enqueue(key, order, OutboundClient.requestBody(order),
            e.errorCode(), e.getMessage(), now);
        deadLetterCount++;
        audit.append("DEAD_LETTER", order.code(),
            e.errorCode() + "：" + e.getMessage() + "；幂等键 " + key);
      }
    }

    // 只有整批全部受理才推进到 DONE；有死信或认证中断时停在 SUBMIT，供续跑恢复
    setStage(batchId, (!authStopped && deadLetterCount == 0 && errorCounts.isEmpty())
        ? BatchStage.DONE : BatchStage.SUBMIT);
    return new BatchSummary(orders.size(), success, deadLetterCount, skipped,
        errorCounts, accepted);
  }

  /** 重放死信：复用原幂等键，已成功条目不重复提交，逐条更新状态。 */
  public int replayDeadLetters() {
    return deadLetters.replay(letter -> {
      ChangeOrder order = letter.order();
      Receipt receipt = client.submit(order.withConfirmation(true, Instant.now()));
      accepted.put(letter.key(), receipt);
      deadLetters.markSucceeded(letter.key(), receipt);
      selections.markSubmitted(order.code());
      audit.append("REPLAY_OK", order.code(),
          "死信重放成功，复用幂等键 " + letter.key() + "，回执 " + receipt.receiptNo());
      return receipt;
    });
  }

  private static void count(Map<String, Integer> counts, String code) {
    counts.put(code, counts.getOrDefault(code, 0) + 1);
  }
}
