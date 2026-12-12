package com.chaosforge.dictaudit.ingest;

import com.chaosforge.dictaudit.model.ChargeItem;
import java.util.List;

/**
 * 四形态统一取数接口：listItems() 产出同一 ChargeItem 内部结构。
 *
 * <p>四个 adapter（正式接口 / 只读数据库视图 / 文件投递 / 官方公开目录）都实现此接口，
 * conformance 测试断言同一份样例走四路逐字段相等。
 */
public interface ChargeItemSource {

  /** @return 取数形态标识 */
  String name();

  /** @return 统一结构的目录条目列表（失败不静默丢，见 IngestResult.failures） */
  List<ChargeItem> listItems() throws Exception;

  /** @return 本次取数的完整结果（含失败条目与警告） */
  IngestResult read() throws Exception;
}
