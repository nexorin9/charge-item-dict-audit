package com.chaosforge.dictaudit.submit;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 内存死信队列：单条提交失败不拖垮整批，但失败也不能悄悄消失。
 *
 * <p>每条保留原始请求体、错误码、错误文案、重试次数与最后错误时间；重放复用原幂等键
 * （键即 entry 的 key），已成功的条目不再重复提交。真正落库由状态库侧承担，本类是可注入
 * 的内存实现，状态语义与库表一致。
 */
public final class DeadLetterQueue {

  /** 死信状态。 */
  public enum LetterStatus {
    PENDING, RESOLVED
  }

  /** 一条死信。 */
  public static final class DeadLetter {
    private final String key;
    private final ChangeOrder order;
    private final String requestBody;
    private String errorCode;
    private String errorDetail;
    private int retries;
    private Instant lastErrorAt;
    private LetterStatus status;
    private Receipt receipt;

    private DeadLetter(String key, ChangeOrder order, String requestBody, String errorCode,
                       String errorDetail, Instant lastErrorAt) {
      this.key = key;
      this.order = order;
      this.requestBody = requestBody;
      this.errorCode = errorCode;
      this.errorDetail = errorDetail;
      this.retries = 0;
      this.lastErrorAt = lastErrorAt;
      this.status = LetterStatus.PENDING;
    }

    public String key() { return key; }
    public ChangeOrder order() { return order; }
    public String requestBody() { return requestBody; }
    public String errorCode() { return errorCode; }
    public String errorDetail() { return errorDetail; }
    /** @return 重放失败次数（首次提交失败不计入） */
    public int retries() { return retries; }
    public Instant lastErrorAt() { return lastErrorAt; }
    public LetterStatus status() { return status; }
    public Receipt receipt() { return receipt; }
  }

  /** 重放处理器：入参是死信原条目，返回成功回执；失败抛异常由队列记账。 */
  @FunctionalInterface
  public interface ReplayHandler {
    Receipt apply(DeadLetter letter);
  }

  private final Map<String, DeadLetter> letters = new LinkedHashMap<>();
  private final Map<String, Receipt> succeeded = new LinkedHashMap<>();

  /** 失败入队：同一个幂等键只保留一条，重复失败更新错误与时间。 */
  public synchronized DeadLetter enqueue(String key, ChangeOrder order, String requestBody,
                                          String errorCode, String errorDetail, Instant at) {
    Objects.requireNonNull(key, "key 不能为空");
    Objects.requireNonNull(order, "order 不能为空");
    if (succeeded.containsKey(key)) {
      // 已成功的条目绝不因重复失败回写而重新入队
      return null;
    }
    DeadLetter letter = letters.get(key);
    if (letter == null) {
      letter = new DeadLetter(key, order, requestBody, errorCode, errorDetail, at);
      letters.put(key, letter);
    } else {
      letter.errorCode = errorCode;
      letter.errorDetail = errorDetail;
      letter.lastErrorAt = at;
    }
    return letter;
  }

  /** 提交成功（含 409 复用回执）后登记，后续同键不再提交、死信标记为已解决。 */
  public synchronized void markSucceeded(String key, Receipt receipt) {
    if (key == null || receipt == null) {
      return;
    }
    succeeded.put(key, receipt);
    DeadLetter letter = letters.get(key);
    if (letter != null) {
      letter.status = LetterStatus.RESOLVED;
      letter.receipt = receipt;
      letter.errorDetail = "已重放成功，复用回执 " + receipt.receiptNo();
      letter.lastErrorAt = Instant.now();
    }
  }

  public synchronized boolean hasSucceeded(String key) {
    return succeeded.containsKey(key);
  }

  public synchronized Receipt receiptOf(String key) {
    return succeeded.get(key);
  }

  public synchronized boolean hasPending(String key) {
    DeadLetter letter = letters.get(key);
    return letter != null && letter.status == LetterStatus.PENDING;
  }

  /** @return 全部死信的只读快照（含已解决条目） */
  public synchronized Map<String, DeadLetter> all() {
    return Collections.unmodifiableMap(new LinkedHashMap<>(letters));
  }

  /** @return 待重放死信的只读快照 */
  public synchronized Map<String, DeadLetter> pending() {
    Map<String, DeadLetter> result = new LinkedHashMap<>();
    for (Map.Entry<String, DeadLetter> e : letters.entrySet()) {
      if (e.getValue().status() == LetterStatus.PENDING) {
        result.put(e.getKey(), e.getValue());
      }
    }
    return Collections.unmodifiableMap(result);
  }

  /**
   * 逐条重放：复用原幂等键（由 handler 按死信里的原单重建同一请求），已成功条目跳过，
   * 单条重放失败只更新该条的错误记账，不影响其余条目。
   *
   * @return 本次重放成功的条数
   */
  public int replay(ReplayHandler handler) {
    Objects.requireNonNull(handler, "handler 不能为空");
    int succeededCount = 0;
    for (DeadLetter letter : pending().values()) {
      if (hasSucceeded(letter.key())) {
        continue;
      }
      try {
        Receipt receipt = handler.apply(letter);
        if (receipt == null) {
          throw new IllegalStateException("重放处理器未返回回执，按失败处理");
        }
        markSucceeded(letter.key(), receipt);
        succeededCount++;
      } catch (RuntimeException e) {
        synchronized (this) {
          letter.retries++;
          letter.errorCode = e instanceof OutboundClient.SubmitException
              ? ((OutboundClient.SubmitException) e).errorCode()
              : "E-SUBMIT-REPLAY";
          letter.errorDetail = e.getMessage() == null ? e.toString() : e.getMessage();
          letter.lastErrorAt = Instant.now();
        }
      }
    }
    return succeededCount;
  }
}
