package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** 语义判定结论：四值 + 理由 + 依据行号/条款 + 拒判原因 + 调用元数据（任务 33/34/38）。 */
public final class Judgement {
  private final String code;
  private final String targetCode;
  private final Verdict verdict;
  private final String reason;
  private final String basisClause;
  private final List<SourceRef> basisSources;
  private final String refusalReason;
  private final String requestId;
  private final int retries;
  private final long durationMs;
  private final boolean rejected;
  private final String ruleVersion;

  private Judgement(Builder builder) {
    this.code = builder.code;
    this.targetCode = builder.targetCode;
    this.verdict = builder.verdict;
    this.reason = builder.reason == null ? "" : builder.reason;
    this.basisClause = builder.basisClause == null ? "" : builder.basisClause;
    this.basisSources = Collections.unmodifiableList(new ArrayList<>(builder.basisSources));
    this.refusalReason = builder.refusalReason == null ? "" : builder.refusalReason;
    this.requestId = builder.requestId == null ? "" : builder.requestId;
    this.retries = builder.retries;
    this.durationMs = builder.durationMs;
    this.rejected = builder.rejected;
    this.ruleVersion = builder.ruleVersion == null ? "v1" : builder.ruleVersion;
  }

  public String code() { return code; }
  public String targetCode() { return targetCode; }
  public Verdict verdict() { return verdict; }
  public String reason() { return reason; }
  public String basisClause() { return basisClause; }
  public List<SourceRef> basisSources() { return basisSources; }
  public String refusalReason() { return refusalReason; }
  public String requestId() { return requestId; }
  public int retries() { return retries; }
  public long durationMs() { return durationMs; }
  public boolean rejected() { return rejected; }
  public String ruleVersion() { return ruleVersion; }

  public static Builder builder() { return new Builder(); }

  public static final class Builder {
    private String code;
    private String targetCode;
    private Verdict verdict = Verdict.UNKNOWN;
    private String reason;
    private String basisClause;
    private final List<SourceRef> basisSources = new ArrayList<>();
    private String refusalReason;
    private String requestId;
    private int retries;
    private long durationMs;
    private boolean rejected;
    private String ruleVersion;

    public Builder code(String v) { this.code = v; return this; }
    public Builder targetCode(String v) { this.targetCode = v; return this; }
    public Builder verdict(Verdict v) { this.verdict = v == null ? Verdict.UNKNOWN : v; return this; }
    public Builder reason(String v) { this.reason = v; return this; }
    public Builder basisClause(String v) { this.basisClause = v; return this; }
    public Builder basisSource(SourceRef v) { if (v != null) this.basisSources.add(v); return this; }
    public Builder basisSources(List<SourceRef> vs) { if (vs != null) this.basisSources.addAll(vs); return this; }
    public Builder refusalReason(String v) { this.refusalReason = v; return this; }
    public Builder requestId(String v) { this.requestId = v; return this; }
    public Builder retries(int v) { this.retries = v; return this; }
    public Builder durationMs(long v) { this.durationMs = v; return this; }
    public Builder rejected(boolean v) { this.rejected = v; return this; }
    public Builder ruleVersion(String v) { this.ruleVersion = v; return this; }
    public Judgement build() {
      Objects.requireNonNull(code, "code 不能为空");
      return new Judgement(this);
    }
  }
}
