package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.config.AppConfig;
import com.chaosforge.dictaudit.io.NameNormalizer;
import com.chaosforge.dictaudit.model.ChargeItem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 候选对生成：六路并行召回，同一 code 对合并召回路，超限按风险分截断（任务 13）。
 *
 * <p>六路：归一名称 / 汉字拼音首字 / 类别码 / 内涵关键词 / 官方码前缀 / 别名映射。
 * 任一路命中即进候选，召回路记入 {@link CandidatePair#recallChannels()}，
 * 供「为什么这对会被判」的可核对性与召回分析使用。
 */
public final class CandidateGenerator {

  public static final String CH_NAME = "name_norm";
  public static final String CH_PINYIN = "pinyin";
  public static final String CH_ALIAS = "alias";
  public static final String CH_CATEGORY = "category";
  public static final String CH_CONTENT = "content_keyword";
  public static final String CH_OFFICIAL = "official_prefix";

  private CandidateGenerator() {}

  /** 候选生成结果：截断后的候选、截断条数与各召回路命中对数。 */
  public static final class Result {
    private final List<CandidatePair> pairs;
    private final int truncatedCount;
    private final int beforeLimit;
    private final Map<String, Integer> channelCounts;

    Result(List<CandidatePair> pairs, int truncatedCount, int beforeLimit,
           Map<String, Integer> channelCounts) {
      this.pairs = Collections.unmodifiableList(new ArrayList<>(pairs));
      this.truncatedCount = truncatedCount;
      this.beforeLimit = beforeLimit;
      this.channelCounts = Collections.unmodifiableMap(new LinkedHashMap<>(channelCounts));
    }

    public List<CandidatePair> pairs() { return pairs; }
    public int truncatedCount() { return truncatedCount; }
    public int beforeLimit() { return beforeLimit; }
    public Map<String, Integer> channelCounts() { return channelCounts; }
    public int size() { return pairs.size(); }
  }

  /** @return 用配置里的候选上限生成候选 */
  public static Result generate(List<ChargeItem> items) {
    return generate(items, AppConfig.get().candidateLimit());
  }

  /**
   * @param items 目录条目
   * @param limit 候选上限（≤0 时视为 1）
   * @return 去重、截断后的候选集
   */
  public static Result generate(List<ChargeItem> items, int limit) {
    List<CandidatePair> raw = new ArrayList<>();
    for (int i = 0; i < items.size(); i++) {
      for (int j = i + 1; j < items.size(); j++) {
        ChargeItem left = items.get(i);
        ChargeItem right = items.get(j);
        Set<String> channels = channelsOf(left, right);
        if (!channels.isEmpty()) {
          raw.add(new CandidatePair(left, right, channels, riskOf(left, right, channels)));
        }
      }
    }
    return mergeAndLimit(raw, limit);
  }

  /**
   * 合并同一 code 对的召回路并按风险分截断；字面基线复用这一步保证口径一致。
   */
  static Result mergeAndLimit(List<CandidatePair> raw, int limit) {
    Map<String, CandidatePair> merged = new LinkedHashMap<>();
    Map<String, Set<String>> allChannels = new LinkedHashMap<>();
    for (CandidatePair pair : raw) {
      String key = pair.key();
      allChannels.computeIfAbsent(key, k -> new LinkedHashSet<>()).addAll(pair.recallChannels());
      CandidatePair old = merged.get(key);
      if (old == null || pair.recallChannels().size() >= old.recallChannels().size()) {
        merged.put(key, pair);
      }
    }
    List<CandidatePair> pairs = new ArrayList<>();
    for (Map.Entry<String, Set<String>> entry : allChannels.entrySet()) {
      CandidatePair representative = merged.get(entry.getKey());
      Set<String> union = entry.getValue();
      pairs.add(new CandidatePair(representative.left(), representative.right(), union,
          riskOf(representative.left(), representative.right(), union)));
    }
    pairs.sort(Comparator.comparingDouble(CandidatePair::riskScore).reversed()
        .thenComparing(CandidatePair::key));

    Map<String, Integer> channelCounts = new LinkedHashMap<>();
    for (CandidatePair pair : pairs) {
      for (String channel : pair.recallChannels()) {
        channelCounts.merge(channel, 1, Integer::sum);
      }
    }
    int effectiveLimit = Math.max(1, limit);
    int before = pairs.size();
    List<CandidatePair> kept = pairs.size() > effectiveLimit
        ? new ArrayList<>(pairs.subList(0, effectiveLimit)) : pairs;
    return new Result(kept, before - kept.size(), before, channelCounts);
  }

  private static Set<String> channelsOf(ChargeItem left, ChargeItem right) {
    Set<String> channels = new LinkedHashSet<>();
    String a = NameNormalizer.normalize(left.name());
    String b = NameNormalizer.normalize(right.name());
    if (!a.isEmpty() && a.equals(b)) {
      channels.add(CH_NAME);
    }
    String pa = pinyinInitials(a);
    String pb = pinyinInitials(b);
    if (!pa.isEmpty() && pa.equals(pb)) {
      channels.add(CH_PINYIN);
    }
    for (String alias : left.aliases()) {
      String normalized = NameNormalizer.normalize(alias);
      if (!normalized.isEmpty() && (normalized.equals(b) || right.aliases().stream()
          .map(NameNormalizer::normalize).anyMatch(normalized::equals))) {
        channels.add(CH_ALIAS);
        break;
      }
    }
    if (channels.isEmpty()) {
      for (String alias : right.aliases()) {
        String normalized = NameNormalizer.normalize(alias);
        if (!normalized.isEmpty() && normalized.equals(a)) {
          channels.add(CH_ALIAS);
          break;
        }
      }
    }
    if (left.categoryCode() != null && left.categoryCode().equals(right.categoryCode())) {
      channels.add(CH_CATEGORY);
    }
    Set<String> ka = contentKeywords(left.content());
    Set<String> kb = contentKeywords(right.content());
    for (String keyword : ka) {
      if (kb.contains(keyword)) {
        channels.add(CH_CONTENT);
        break;
      }
    }
    if (left.officialCode() != null && right.officialCode() != null
        && left.officialCode().length() >= 3 && right.officialCode().length() >= 3
        && left.officialCode().substring(0, 3).equals(right.officialCode().substring(0, 3))) {
      channels.add(CH_OFFICIAL);
    }
    return channels;
  }

  /** @return 内涵关键词集合：按常见分隔词切开，保留长度≥2 的片段 */
  static Set<String> contentKeywords(String content) {
    Set<String> keywords = new LinkedHashSet<>();
    if (content == null || content.trim().isEmpty()) {
      return keywords;
    }
    String normalized = NameNormalizer.normalize(content);
    for (String part : normalized.split("[含包括及与和，,、；;：:（）()]+")) {
      String token = part.trim();
      if (token.length() >= 2) {
        keywords.add(token);
      }
    }
    return keywords;
  }

  /** 风险分：召回路数 + 名称字面相似度 + 内涵关键词重合度，归一到 [0,1] */
  static double riskOf(ChargeItem left, ChargeItem right, Set<String> channels) {
    double nameSim = similarity(NameNormalizer.normalize(left.name()),
        NameNormalizer.normalize(right.name()));
    Set<String> ka = contentKeywords(left.content());
    Set<String> kb = contentKeywords(right.content());
    double contentOverlap = 0;
    if (!ka.isEmpty() && !kb.isEmpty()) {
      int shared = 0;
      for (String keyword : ka) {
        if (kb.contains(keyword)) {
          shared++;
        }
      }
      contentOverlap = (double) shared / Math.max(ka.size(), kb.size());
    }
    double score = 0.10 * channels.size() + 0.45 * nameSim + 0.25 * contentOverlap;
    return Math.round(Math.min(1.0, score) * 10000.0) / 10000.0;
  }

  /** @return 编辑距离相似度 1 - dist/maxLen，两串皆空时记 1 */
  static double similarity(String a, String b) {
    if (a.isEmpty() && b.isEmpty()) {
      return 1.0;
    }
    int max = Math.max(a.length(), b.length());
    if (max == 0) {
      return 1.0;
    }
    return 1.0 - (double) editDistance(a, b) / max;
  }

  /** @return Levenshtein 编辑距离 */
  static int editDistance(String a, String b) {
    int[] previous = new int[b.length() + 1];
    int[] current = new int[b.length() + 1];
    for (int j = 0; j <= b.length(); j++) {
      previous[j] = j;
    }
    for (int i = 1; i <= a.length(); i++) {
      current[0] = i;
      for (int j = 1; j <= b.length(); j++) {
        int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
        current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1),
            previous[j - 1] + cost);
      }
      int[] swap = previous;
      previous = current;
      current = swap;
    }
    return previous[b.length()];
  }

  /**
   * @return 汉字拼音首字串（未收录的字原样保留，保证不引依赖也能做近音召回）
   */
  static String pinyinInitials(String name) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < name.length(); i++) {
      char ch = name.charAt(i);
      String initial = INITIALS.get(ch);
      sb.append(initial == null ? ch : initial.charAt(0));
    }
    return sb.toString();
  }

  /** 常见汉字拼音首字表（覆盖价表高频字；未收录字原样保留） */
  private static final Map<Character, String> INITIALS = initials();

  private static Map<Character, String> initials() {
    String[] groups = {
        "a啊阿埃挨癌矮爱",
        "b八白百般包胞保报本鼻比闭变标病波部不部",
        "c采彩参残草层差常长场超沉成成充冲抽出初除触穿传垂磁次从粗存错",
        "d大代胆当刀导到低滴底地第碘电定窦都度短断对盾多",
        "e恶儿耳二",
        "f发翻反方房放肥非肺分封缝否复副腹",
        "g干肝感高跟功供骨固冠管灌光归规硅过",
        "h哈海含汉合和核黑恒横红喉后呼护化黄恢活火",
        "j机肌急集及级脊计季家甲假尖减检简建健降交胶焦角脚节结解今金紧进近经静镜居局举聚",
        "k卡开抗考科颗可克空口扣库快宽狂矿",
        "l拉来蓝老雷类冷离理立利连量疗列烈林临磷流硫留隆炉伦罗裸落",
        "m麻马埋脉慢毛没每美门ミ迷密免面民名明摸膜末母目",
        "n内纳脑能尿凝牛浓弄努女",
        "o欧偶",
        "p拍排盘泡培配喷皮脾片平评普",
        "q期齐其气器前钱强切青轻清情球区取全泉缺确",
        "r然人日绒软弱",
        "s三散色沙筛上少舌深神生声实使式事试收手首输束术数双水顺睡丝死松送速塑酸随碎损",
        "t他台太摊探碳唐套特疼提体天添填调贴铁停通同酮透突途推脱椭",
        "w外弯完万网维胃温文稳问钨无五物雾",
        "x西吸洗系细下先显线相相消小效笑些心芯辛新信星行形胸修袖血寻循",
        "y压牙亚严研盐眼验阳样药要液一医依仪移乙异益意因阴音银引印用优友有右诱鱼与语预元原远院月云运",
        "z杂再在早造则增扎渣粘展战zhang长照诊整正证支知脂汁织直植止治中终种重周主注住助转装追准紫自综总足组祖最左作"
    };
    Map<Character, String> map = new HashMap<>();
    for (String group : groups) {
      String initial = group.substring(0, 1);
      for (int i = 1; i < group.length(); i++) {
        char ch = group.charAt(i);
        if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || ch == 'ミ') {
          continue;
        }
        map.putIfAbsent(ch, initial);
      }
    }
    return Collections.unmodifiableMap(map);
  }
}
