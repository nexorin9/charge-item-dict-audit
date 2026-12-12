package com.chaosforge.dictaudit.audit;

/**
 * 体检指标名词表：固定词表，指标名只从这里取。
 *
 * <p>形态沿用「固定指标词表 + 查表缺失给明确未知名」的做法，
 * 词表内容换成院内价表体检口径。
 */
public final class MetricsLabels {

  /** 目录条目总数。 */
  public static final String ITEM_COUNT = "条目数";

  /** 同码条目数（命中 R1 的条目条数）。 */
  public static final String SAME_CODE_ITEM_COUNT = "同码条目数";

  /** 同码组数（组内条目数大于 1 的组）。 */
  public static final String SAME_CODE_GROUP_COUNT = "同码组数";

  /** 疑似重复候选数。 */
  public static final String SUSPECT_DUPLICATE_CANDIDATE_COUNT = "疑似重复候选数";

  /** 命中结论条数。 */
  public static final String FINDING_COUNT = "命中结论条数";

  /** 目录最大层级深度。 */
  public static final String MAX_HIERARCHY_DEPTH = "最大层级深度";

  /** 挂停用父级条目数。 */
  public static final String DISABLED_PARENT_ITEM_COUNT = "挂停用条目数";

  /** 读取时跳过的空行数。 */
  public static final String SKIPPED_BLANK_ROW_COUNT = "跳过空行数";

  /** 读取时跳过的重复表头行数。 */
  public static final String SKIPPED_HEADER_ROW_COUNT = "跳过重复表头行数";

  /** 取数失败行数。 */
  public static final String FAILED_ROW_COUNT = "取数失败行数";

  /** 表头所在物理行号。 */
  public static final String HEADER_ROW_NUMBER = "表头行号";

  /** 疑似重复候选编码清单（列表型指标）。 */
  public static final String SUSPECT_DUPLICATE_CODE_LIST = "疑似重复候选编码清单";

  /** 同码命中分布（映射型指标：编码 → 命中条数）。 */
  public static final String SAME_CODE_HIT_DISTRIBUTION = "同码命中分布";

  private MetricsLabels() {}

  /**
   * @param name 指标名
   * @return 是否是本词表收录的指标
   */
  public static boolean isKnown(String name) {
    switch (name) {
      case ITEM_COUNT:
      case SAME_CODE_ITEM_COUNT:
      case SAME_CODE_GROUP_COUNT:
      case SUSPECT_DUPLICATE_CANDIDATE_COUNT:
      case FINDING_COUNT:
      case MAX_HIERARCHY_DEPTH:
      case DISABLED_PARENT_ITEM_COUNT:
      case SKIPPED_BLANK_ROW_COUNT:
      case SKIPPED_HEADER_ROW_COUNT:
      case FAILED_ROW_COUNT:
      case HEADER_ROW_NUMBER:
        return true;
      default:
        return false;
    }
  }

  /**
   * 查表方式兼容：收录的指标名原样返回，未收录的给明确「未知指标」标记，不静默返回空。
   *
   * @param name 指标名
   * @return 原指标名或未知标记
   */
  public static String labelOrUnknown(String name) {
    return isKnown(name) ? name : "未知指标:" + name;
  }

  /** @return 词表里的全部指标名 */
  public static java.util.List<String> all() {
    return java.util.List.of(
        ITEM_COUNT,
        SAME_CODE_ITEM_COUNT,
        SAME_CODE_GROUP_COUNT,
        SUSPECT_DUPLICATE_CANDIDATE_COUNT,
        FINDING_COUNT,
        MAX_HIERARCHY_DEPTH,
        DISABLED_PARENT_ITEM_COUNT,
        SKIPPED_BLANK_ROW_COUNT,
        SKIPPED_HEADER_ROW_COUNT,
        FAILED_ROW_COUNT,
        HEADER_ROW_NUMBER);
  }
}
