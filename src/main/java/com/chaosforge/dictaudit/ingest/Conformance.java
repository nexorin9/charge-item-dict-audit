package com.chaosforge.dictaudit.ingest;

import com.chaosforge.dictaudit.model.ChargeItem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 取数一致性比对器：同一份样例走四路 adapter，逐字段比对，差异必须为零。
 *
 * <p>默认比对 {@link #BUSINESS_FIELDS}（条目数 + 九个业务字段）。
 * {@code sourceKind} 是「这一条来自哪一路」的路由标识，四路天然不同，
 * 因此不进默认的逐字段相等清单（与 task 11 的字段清单一致）；
 * 需要核对同一路两次取数是否稳定时，可显式传 {@link #ALL_FIELDS} 把 sourceKind 也纳入。
 *
 * <p>差异打印格式：字段名 + 两侧取值，定位到具体是哪一路解释跑偏。
 */
public final class Conformance {

  private Conformance() {}

  /** 可比对字段。 */
  public enum Field {
    ITEM_COUNT("条目数"),
    CODE("code"),
    NAME("name"),
    ALIASES("aliases"),
    PARENT_CODE("parentCode"),
    CATEGORY_CODE("categoryCode"),
    OFFICIAL_CODE("officialCode"),
    CONTENT("content"),
    STATUS("status"),
    SOURCE_VERSION("sourceVersion"),
    SOURCE_KIND("sourceKind");

    private final String label;

    Field(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  /** 四路必须逐字段相等的业务字段（不含路由标识 sourceKind）。 */
  public static final Set<Field> BUSINESS_FIELDS =
      Collections.unmodifiableSet(EnumSet.complementOf(EnumSet.of(Field.SOURCE_KIND)));

  /** 全字段，含 sourceKind；用于同一路两次取数的稳定性核对。 */
  public static final Set<Field> ALL_FIELDS =
      Collections.unmodifiableSet(EnumSet.allOf(Field.class));

  /** 一条差异：字段名 + 两侧取值。 */
  public static final class Difference {
    private final String field;
    private final String left;
    private final String right;

    public Difference(String field, String left, String right) {
      this.field = field;
      this.left = left;
      this.right = right;
    }

    public String field() {
      return field;
    }

    public String left() {
      return left;
    }

    public String right() {
      return right;
    }

    @Override
    public String toString() {
      return "字段「" + field + "」不一致：左=" + left + "，右=" + right;
    }
  }

  /** 默认按业务字段比对两路结果。 */
  public static List<Difference> compare(List<ChargeItem> left, List<ChargeItem> right) {
    return compare(left, right, BUSINESS_FIELDS);
  }

  /** 按指定字段集比对两路结果。 */
  public static List<Difference> compare(
      List<ChargeItem> left, List<ChargeItem> right, Set<Field> fields) {
    List<Difference> differences = new ArrayList<>();
    if (fields.contains(Field.ITEM_COUNT) && left.size() != right.size()) {
      differences.add(
          new Difference(
              Field.ITEM_COUNT.label(), String.valueOf(left.size()), String.valueOf(right.size())));
    }
    int shared = Math.min(left.size(), right.size());
    for (int i = 0; i < shared; i++) {
      ChargeItem a = left.get(i);
      ChargeItem b = right.get(i);
      for (Field field : fields) {
        if (field == Field.ITEM_COUNT) {
          continue;
        }
        String leftValue = value(a, field);
        String rightValue = value(b, field);
        if (!java.util.Objects.equals(leftValue, rightValue)) {
          differences.add(
              new Difference(field.label() + "[" + i + "]", leftValue, rightValue));
        }
      }
    }
    for (int i = shared; i < left.size(); i++) {
      differences.add(
          new Difference("条目[" + i + "]", summarize(left.get(i)), "（右侧无此条目）"));
    }
    for (int i = shared; i < right.size(); i++) {
      differences.add(
          new Difference("条目[" + i + "]", "（左侧无此条目）", summarize(right.get(i))));
    }
    return differences;
  }

  /** 四路/多路两两比对；key 为「A ↔ B」。 */
  public static Map<String, List<Difference>> compareAll(Map<String, List<ChargeItem>> sources) {
    return compareAll(sources, BUSINESS_FIELDS);
  }

  /** 四路/多路两两比对，可指定字段集。 */
  public static Map<String, List<Difference>> compareAll(
      Map<String, List<ChargeItem>> sources, Set<Field> fields) {
    Map<String, List<Difference>> report = new LinkedHashMap<>();
    List<Map.Entry<String, List<ChargeItem>>> entries = new ArrayList<>(sources.entrySet());
    for (int i = 0; i < entries.size(); i++) {
      for (int j = i + 1; j < entries.size(); j++) {
        Map.Entry<String, List<ChargeItem>> a = entries.get(i);
        Map.Entry<String, List<ChargeItem>> b = entries.get(j);
        report.put(a.getKey() + " ↔ " + b.getKey(), compare(a.getValue(), b.getValue(), fields));
      }
    }
    return report;
  }

  /**
   * 生成中文报告文本：每条路线上条目数与每组两两比对的差异数。
   *
   * @param counts 路线名 → 条目数
   * @param report {@link #compareAll(Map)} 的结果
   */
  public static String formatReport(
      Map<String, Integer> counts, Map<String, List<Difference>> report) {
    StringBuilder sb = new StringBuilder("取数一致性报告：");
    for (Map.Entry<String, Integer> entry : counts.entrySet()) {
      sb.append("\n  ").append(entry.getKey()).append(" 条目数=").append(entry.getValue());
    }
    for (Map.Entry<String, List<Difference>> entry : report.entrySet()) {
      sb.append("\n  ").append(entry.getKey()).append(" 字段差异数=").append(entry.getValue().size());
      for (Difference difference : entry.getValue()) {
        sb.append("\n    - ").append(difference);
      }
    }
    return sb.toString();
  }

  private static String value(ChargeItem item, Field field) {
    switch (field) {
      case CODE:
        return item.code();
      case NAME:
        return item.name();
      case ALIASES:
        return String.join("|", item.aliases());
      case PARENT_CODE:
        return item.parentCode();
      case CATEGORY_CODE:
        return item.categoryCode();
      case OFFICIAL_CODE:
        return item.officialCode();
      case CONTENT:
        return item.content();
      case STATUS:
        return item.status() == null ? null : item.status().name();
      case SOURCE_VERSION:
        return item.source().sourceVersion();
      case SOURCE_KIND:
        return item.source().sourceKind() == null ? null : item.source().sourceKind().name();
      case ITEM_COUNT:
      default:
        return null;
    }
  }

  private static String summarize(ChargeItem item) {
    return "code=" + item.code() + ", name=" + item.name();
  }
}
