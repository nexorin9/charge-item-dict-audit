package com.chaosforge.dictaudit.semantic;

import com.chaosforge.dictaudit.model.ChargeItem;

/**
 * 统筹区口径辅助：{@link ChargeItem} 的共享模型不含 scope 字段，入口层把口径写进
 * {@code source().sourceVersion()} 的 {@code scope=xxx} 段，避免改动共享底座。
 *
 * <p>两边口径都给出且不一致即视为口径冲突（禁答护栏之一）。
 */
final class ScopeSupport {

  private ScopeSupport() {}

  static String scopeOf(ChargeItem item) {
    if (item == null || item.source() == null) {
      return "";
    }
    String version = item.source().sourceVersion();
    if (version == null || !version.startsWith("scope=")) {
      return "";
    }
    return version.substring("scope=".length()).trim();
  }

  static boolean conflict(ChargeItem left, ChargeItem right) {
    String a = scopeOf(left);
    String b = scopeOf(right);
    return !a.isEmpty() && !b.isEmpty() && !a.equals(b);
  }
}
