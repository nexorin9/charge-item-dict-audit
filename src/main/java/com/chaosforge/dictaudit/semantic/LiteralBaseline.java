package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.config.AppConfig;
import com.chaosforge.dictaudit.io.NameNormalizer;
import com.chaosforge.dictaudit.model.ChargeItem;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 纯字面基线：归一串相等 + 编辑距离相似 + 通用词表命中（任务 13/36 的方案 A）。
 *
 * <p>刻意<b>不</b>用别名映射、拼音与语义内涵推断——它代表「没有语义能力时能做到多少」，
 * 用来量化多路召回 + 模型判定的增量 K。
 */
public final class LiteralBaseline {

  public static final String CH_NORM = "literal_norm";
  public static final String CH_EDIT = "literal_edit";
  public static final String CH_WORD = "literal_word";

  /** 编辑距离相似度门槛：0.80（60 例金标准里「血常规检验/血常规检查」恰好压线召回） */
  public static final double EDIT_THRESHOLD = 0.80;

  /** 通用医疗词表：只认字面高频词，不收录同义/俗称关系 */
  private static final Set<String> WORDS = new LinkedHashSet<>(Arrays.asList(
      "检查", "检验", "分析", "诊察", "诊疗", "注射", "给药", "输液", "滴注", "超声",
      "探查", "平扫", "扫描", "心电", "尿", "血型", "鉴定", "灌肠", "换药", "拆线",
      "缝合", "雾化", "吸入", "吸氧", "床位", "护理", "手术", "治疗", "诊断", "化验",
      "费用", "材料", "麻醉", "造影", "透析", "引流", "置换", "内镜", "活检", "康复",
      "理疗", "穿刺", "切除", "复位", "培养", "监测", "缝合"));

  private LiteralBaseline() {}

  /** 基线结果，复用候选生成器的合并/截断口径 */
  public static final class Result {
    private final CandidateGenerator.Result inner;

    Result(CandidateGenerator.Result inner) {
      this.inner = inner;
    }

    public List<CandidatePair> pairs() { return inner.pairs(); }
    public int size() { return inner.size(); }
    public int truncatedCount() { return inner.truncatedCount(); }
    public int beforeLimit() { return inner.beforeLimit(); }
    public Set<String> keys() {
      Set<String> keys = new LinkedHashSet<>();
      for (CandidatePair pair : pairs()) {
        keys.add(pair.key());
      }
      return keys;
    }
  }

  /** @return 按配置上限跑基线 */
  public static Result recall(List<ChargeItem> items) {
    return recall(items, AppConfig.get().candidateLimit());
  }

  /** @return 按给定上限跑基线 */
  public static Result recall(List<ChargeItem> items, int limit) {
    List<CandidatePair> raw = new ArrayList<>();
    for (int i = 0; i < items.size(); i++) {
      for (int j = i + 1; j < items.size(); j++) {
        ChargeItem left = items.get(i);
        ChargeItem right = items.get(j);
        String a = NameNormalizer.normalize(left.name());
        String b = NameNormalizer.normalize(right.name());
        if (a.isEmpty() || b.isEmpty()) {
          continue;
        }
        Set<String> channels = new LinkedHashSet<>();
        if (a.equals(b)) {
          channels.add(CH_NORM);
        }
        if (CandidateGenerator.similarity(a, b) >= EDIT_THRESHOLD) {
          channels.add(CH_EDIT);
        }
        if (sharedWord(a, b)) {
          channels.add(CH_WORD);
        }
        if (!channels.isEmpty()) {
          raw.add(new CandidatePair(left, right, channels,
              CandidateGenerator.riskOf(left, right, channels)));
        }
      }
    }
    return new Result(CandidateGenerator.mergeAndLimit(raw, limit));
  }

  private static boolean sharedWord(String a, String b) {
    for (String word : WORDS) {
      if (a.contains(word) && b.contains(word)) {
        return true;
      }
    }
    return false;
  }
}
