package com.chaosforge.dictaudit.audit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 14 类费用映射表（R4 用）。
 *
 * <p>依据：《医疗保障基金结算清单填写规范》§1「医疗收费信息 98 项」——
 * 14 类费用（床位/诊察/检查/化验/治疗/手术/护理/卫生材料/西药/中药饮片/中成药/一般诊疗/挂号/其他）。
 *
 * <p>映射口径：类别码取前两位（兼容 {@code 01} 与 {@code 0101} 两种院内写法），
 * 官方 9 位码取前两位作为类别前缀。两者用同一张表对齐到 14 类费用。
 * 表里查不到的取值一律返回 {@link #UNKNOWN}，并附中文说明，不猜类别。
 */
public final class CategoryMapper {

  /** 映射表版本号（随类别表调整递增）。 */
  public static final String VERSION = "14cat-v1";

  /** 未知类别的占位结果。 */
  public static final CategoryEntry UNKNOWN =
      new CategoryEntry("", "unknown", "", "映射表未收录该类别");

  /** 一条 14 类映射：类别码前两位 + 类名 + 官方码前缀 + 依据序号。 */
  public static final class CategoryEntry {
    private final String code;
    private final String name;
    private final String officialPrefix;
    private final String note;

    public CategoryEntry(String code, String name, String officialPrefix, String note) {
      this.code = code;
      this.name = name;
      this.officialPrefix = officialPrefix;
      this.note = note;
    }

    public String code() { return code; }
    public String name() { return name; }
    public String officialPrefix() { return officialPrefix; }
    public String note() { return note; }

    /** @return 是否是未收录的未知类别 */
    public boolean isUnknown() { return this == UNKNOWN || code.isEmpty(); }

    @Override
    public String toString() { return code + " " + name; }
  }

  private static final List<CategoryEntry> ENTRIES;
  private static final Map<String, CategoryEntry> BY_CODE;
  private static final Map<String, CategoryEntry> BY_PREFIX;

  static {
    // 顺序与结算清单 §1 的 14 类费用列举顺序一致；前缀与类别码同号，便于逐条对账。
    List<CategoryEntry> list = new ArrayList<>();
    list.add(new CategoryEntry("01", "床位", "01", "1/14 床位"));
    list.add(new CategoryEntry("02", "诊察", "02", "2/14 诊察"));
    list.add(new CategoryEntry("03", "检查", "03", "3/14 检查"));
    list.add(new CategoryEntry("04", "化验", "04", "4/14 化验"));
    list.add(new CategoryEntry("05", "治疗", "05", "5/14 治疗"));
    list.add(new CategoryEntry("06", "手术", "06", "6/14 手术"));
    list.add(new CategoryEntry("07", "护理", "07", "7/14 护理"));
    list.add(new CategoryEntry("08", "卫生材料", "08", "8/14 卫生材料"));
    list.add(new CategoryEntry("09", "西药", "09", "9/14 西药"));
    list.add(new CategoryEntry("10", "中药饮片", "10", "10/14 中药饮片"));
    list.add(new CategoryEntry("11", "中成药", "11", "11/14 中成药"));
    list.add(new CategoryEntry("12", "一般诊疗", "12", "12/14 一般诊疗"));
    list.add(new CategoryEntry("13", "挂号", "13", "13/14 挂号"));
    list.add(new CategoryEntry("14", "其他", "14", "14/14 其他"));
    ENTRIES = Collections.unmodifiableList(list);
    Map<String, CategoryEntry> byCode = new LinkedHashMap<>();
    Map<String, CategoryEntry> byPrefix = new LinkedHashMap<>();
    for (CategoryEntry entry : ENTRIES) {
      byCode.put(entry.code(), entry);
      byPrefix.put(entry.officialPrefix(), entry);
    }
    BY_CODE = Collections.unmodifiableMap(byCode);
    BY_PREFIX = Collections.unmodifiableMap(byPrefix);
  }

  private CategoryMapper() {}

  /** @return 映射表（只读，14 条） */
  public static List<CategoryEntry> all() { return ENTRIES; }

  /** @return 映射表条数 */
  public static int size() { return ENTRIES.size(); }

  /**
   * @param categoryCode 院内类别码（01 / 0101 均可）
   * @return 对应的 14 类费用；查不到返回 {@link #UNKNOWN}
   */
  public static CategoryEntry map(String categoryCode) {
    String key = prefix(categoryCode);
    if (key == null) {
      return UNKNOWN;
    }
    CategoryEntry entry = BY_CODE.get(key);
    return entry == null ? UNKNOWN : entry;
  }

  /**
   * @param officialCode 官方 9 位码（或其前两位）
   * @return 官方码前缀对应的 14 类费用；查不到返回 {@link #UNKNOWN}
   */
  public static CategoryEntry fromOfficialCode(String officialCode) {
    String key = prefix(officialCode);
    if (key == null) {
      return UNKNOWN;
    }
    CategoryEntry entry = BY_PREFIX.get(key);
    return entry == null ? UNKNOWN : entry;
  }

  /** @param name 14 类费用类名 @return 是否在表内 */
  public static boolean isKnownName(String name) {
    for (CategoryEntry entry : ENTRIES) {
      if (entry.name().equals(name)) {
        return true;
      }
    }
    return false;
  }

  /**
   * 取前两位；不足两位、含非数字时返回 null（显式未知，不静默兜底）。
   */
  private static String prefix(String value) {
    if (value == null || value.trim().length() < 2) {
      return null;
    }
    String trimmed = value.trim();
    char first = trimmed.charAt(0);
    char second = trimmed.charAt(1);
    if (!Character.isDigit(first) || !Character.isDigit(second)) {
      return null;
    }
    return String.valueOf(new char[] {first, second});
  }
}
