package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.io.NameNormalizer;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.model.Verdict;
import com.chaosforge.dictaudit.rules.RuleSet;
import java.util.ArrayList;
import java.util.List;

/**
 * 确定性<b>离线判定器</b>：本环境没有真实模型凭证，金标准对拍与召回增量对拍用它模拟
 * 「模型在候选集内的判定」。它不是线上判定路径——线上唯一出口是
 * {@link OpenAiCompatibleModelGateway}，二者输出同为 {@link Judgement}。
 *
 * <p>判定顺序（宁可不可判）：
 * <ol>
 *   <li>内涵为空 / 跨统筹区口径冲突 / 近似互斥词冲突 → unknown + 拒判原因；</li>
 *   <li>「不含 X」反向豁免 → unrelated（标 excluded_by_clause）；</li>
 *   <li>内涵相同 → duplicate；</li>
 *   <li>一方内涵包含另一方名称或内涵 → contained；</li>
 *   <li>其余 → unrelated。</li>
 * </ol>
 */
public final class OfflineDeterministicJudge {

  /** 互斥词对：命中即拒判（左右术式/部位/左右侧看似相近实则不同） */
  private static final String[][] CONFLICTS = {
      {"动脉", "静脉"}, {"肾", "输尿管"}, {"心房", "心室"}, {"房颤", "室速"},
      {"腰椎", "胸椎"}, {"前房", "后房"}, {"部分", "全部"}, {"桡骨", "尺骨"},
      {"左心室", "右心室"}, {"左室", "右室"}
  };

  private final String basisClause;
  private final String ruleVersion;

  public OfflineDeterministicJudge() {
    this(RuleSet.builtin());
  }

  public OfflineDeterministicJudge(RuleSet ruleSet) {
    this.basisClause = ruleSet.get("R5") == null ? "" : ruleSet.get("R5").basisRef();
    this.ruleVersion = ruleSet.version();
  }

  /** @return 带两条原文行与依据条款的确定性结论 */
  public Judgement judge(CandidatePair pair) {
    Verdict verdict = verdictOf(pair.left(), pair.right());
    String refusalReason = refusalOf(pair.left(), pair.right(), verdict);
    String reason = switch (verdict) {
      case DUPLICATE -> "两条内涵一致，写法差异不影响所指项目";
      case CONTAINED -> "一方内涵已包含另一方的项目内涵或步骤";
      case UNRELATED -> "内涵无包含关系，且未命中同义或别名映射";
      case UNKNOWN -> "触发禁答护栏，交人工队列";
    };
    List<SourceRef> sources = new ArrayList<>();
    sources.add(pair.left().source());
    sources.add(pair.right().source());
    return FourValueJudge.verdict(pair, verdict, reason, basisClause, sources,
        refusalReason, ruleVersion);
  }

  /** @return 纯判定值（供字面基线对照与规模压测复用） */
  public static Verdict verdictOf(ChargeItem left, ChargeItem right) {
    String leftContent = norm(left.content());
    String rightContent = norm(right.content());
    if (leftContent.isEmpty() || rightContent.isEmpty()) {
      return Verdict.UNKNOWN;
    }
    if (ScopeSupport.conflict(left, right)) {
      return Verdict.UNKNOWN;
    }
    String leftText = norm(left.name()) + leftContent;
    String rightText = norm(right.name()) + rightContent;
    for (String[] conflict : CONFLICTS) {
      if ((leftText.contains(conflict[0]) && rightText.contains(conflict[1]))
          || (leftText.contains(conflict[1]) && rightText.contains(conflict[0]))) {
        return Verdict.UNKNOWN;
      }
    }
    if (excluded(left, right) || excluded(right, left)) {
      return Verdict.UNRELATED;
    }
    if (leftContent.equals(rightContent)) {
      return Verdict.DUPLICATE;
    }
    String leftName = norm(left.name());
    String rightName = norm(right.name());
    if ((!leftName.isEmpty() && rightContent.contains(leftName))
        || (!rightName.isEmpty() && leftContent.contains(rightName))
        || (!leftContent.isEmpty() && rightContent.contains(leftContent))
        || (!rightContent.isEmpty() && leftContent.contains(rightContent))) {
      return Verdict.CONTAINED;
    }
    return Verdict.UNRELATED;
  }

  /** @return unknown 的拒判原因；非 unknown 返回空串 */
  static String refusalOf(ChargeItem left, ChargeItem right, Verdict verdict) {
    if (verdict != Verdict.UNKNOWN) {
      return "";
    }
    if (left.content() == null || left.content().trim().isEmpty()
        || right.content() == null || right.content().trim().isEmpty()) {
      return "项目内涵为空，禁止语义判定";
    }
    if (ScopeSupport.conflict(left, right)) {
      return "跨统筹区口径冲突：" + ScopeSupport.scopeOf(left) + " 与 "
          + ScopeSupport.scopeOf(right) + " 执行口径不同";
    }
    return "近似互斥词冲突：部位/左右侧/范围不同，判不了交人工队列";
  }

  /** @return 父项内涵明确写「不含 X」且 X 与对方相关时为 true */
  static boolean excluded(ChargeItem parent, ChargeItem child) {
    String content = norm(parent.content());
    String childName = norm(child.name());
    String childContent = norm(child.content());
    for (int index = content.indexOf("不含"); index >= 0;
         index = content.indexOf("不含", index + 2)) {
      String tail = content.substring(index + 2);
      String segment = tail.split("[，,、；;：:及和与]", -1)[0];
      if (segment.length() < 2) {
        continue;
      }
      if ((!childName.isEmpty() && (segment.contains(childName) || childName.contains(segment)))
          || (!childContent.isEmpty() && childContent.contains(segment))) {
        return true;
      }
    }
    return false;
  }

  private static String norm(String value) {
    return NameNormalizer.normalize(value);
  }
}
