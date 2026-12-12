package com.chaosforge.dictaudit.submit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 幂等键：sha256(batch_id|action|code|target_code|rule_id)。 */
public final class Idempotency {
  private Idempotency() {}

  public static String key(String batchId, String action, String code, String targetCode, String ruleId) {
    String raw = String.join("|",
        nullToEmpty(batchId), nullToEmpty(action), nullToEmpty(code),
        nullToEmpty(targetCode), nullToEmpty(ruleId));
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] bytes = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder(bytes.length * 2);
      for (byte b : bytes) {
        sb.append(String.format("%02x", b & 0xff));
      }
      return sb.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 不可用", e);
    }
  }

  private static String nullToEmpty(String v) { return v == null ? "" : v; }
}
