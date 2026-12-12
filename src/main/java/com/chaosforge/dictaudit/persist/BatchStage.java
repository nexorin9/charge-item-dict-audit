package com.chaosforge.dictaudit.persist;

/** 批次阶段（断点续跑）：取数 → 归一 → 体检 → 语义 → 勾选 → 提交。 */
public enum BatchStage {
  INGEST(1), NORMALIZE(2), AUDIT(3), SEMANTIC(4), SELECTION(5), SUBMIT(6), DONE(7);

  private final int order;
  BatchStage(int order) { this.order = order; }
  public int order() { return order; }

  public BatchStage next() {
    BatchStage[] values = values();
    int index = this.ordinal() + 1;
    return index < values.length ? values[index] : DONE;
  }
}
