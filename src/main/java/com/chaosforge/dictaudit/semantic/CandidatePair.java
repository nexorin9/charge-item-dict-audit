package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.model.ChargeItem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 一对候选：两条 ChargeItem + 召回路标记 + 风险分（任务 13）。 */
public final class CandidatePair {
  private final ChargeItem left;
  private final ChargeItem right;
  private final Set<String> recallChannels;
  private final double riskScore;

  public CandidatePair(ChargeItem left, ChargeItem right, Set<String> recallChannels, double riskScore) {
    this.left = Objects.requireNonNull(left, "left 不能为空");
    this.right = Objects.requireNonNull(right, "right 不能为空");
    this.recallChannels = Collections.unmodifiableSet(new LinkedHashSet<>(recallChannels));
    this.riskScore = riskScore;
  }

  public ChargeItem left() { return left; }
  public ChargeItem right() { return right; }
  public Set<String> recallChannels() { return recallChannels; }
  public double riskScore() { return riskScore; }
  /** @return 稳定键：同一 code 对只保留一条候选 */
  public String key() {
    String a = left.code();
    String b = right.code();
    return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
  }
  public CandidatePair withExtraChannel(String channel) {
    Set<String> channels = new LinkedHashSet<>(recallChannels);
    channels.add(channel);
    return new CandidatePair(left, right, channels, riskScore);
  }
  public static Set<String> channels(String... names) {
    Set<String> set = new LinkedHashSet<>();
    Collections.addAll(set, names);
    return set;
  }
}
