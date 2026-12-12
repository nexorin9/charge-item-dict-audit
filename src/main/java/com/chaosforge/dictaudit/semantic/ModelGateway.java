package com.chaosforge.dictaudit.semantic;

import java.util.List;

/**
 * 模型网关：全项目唯一的模型调用出口（ai_role=core）。
 *
 * <p>业务层只依赖此接口，不 import 厂商 SDK；换 base_url 即换供应商。
 */
public interface ModelGateway {

  /** @return 实现名（OpenAI-compatible） */
  String name();

  /**
   * 判断一对候选。
   *
   * @param pair 候选对
   * @param schemaVersion 规则集版本
   * @return 结构化结论；不可达/不合格一律 verdict=unknown 且不抛异常打断批次
   */
  Judgement judge(CandidatePair pair, String schemaVersion);

  /** @return 批量判断（子类可覆写为并发实现） */
  default List<Judgement> judgeAll(List<CandidatePair> pairs, String schemaVersion) {
    List<Judgement> results = new java.util.ArrayList<>();
    for (CandidatePair pair : pairs) {
      results.add(judge(pair, schemaVersion));
    }
    return results;
  }
}
