package com.chaosforge.dictaudit.submit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.model.Action;
import java.net.http.HttpClient;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** 幂等键：同键同值、异键异值，重复提交同回执。 */
class IdempotencyTest {

  @Test
  void sameInputs_sameKey() {
    String a = Idempotency.key("B-1", "merge", "010101001", "010101002", "R1");
    String b = Idempotency.key("B-1", "merge", "010101001", "010101002", "R1");
    assertEquals(a, b);
    assertEquals(64, a.length());
    assertTrue(a.matches("[0-9a-f]{64}"));
  }

  @Test
  void differentInputs_differentKeys() {
    String base = Idempotency.key("B-1", "merge", "010101001", "010101002", "R1");
    assertNotEquals(base, Idempotency.key("B-2", "merge", "010101001", "010101002", "R1"));
    assertNotEquals(base, Idempotency.key("B-1", "rename", "010101001", "010101002", "R1"));
    assertNotEquals(base, Idempotency.key("B-1", "merge", "010101003", "010101002", "R1"));
    assertNotEquals(base, Idempotency.key("B-1", "merge", "010101001", "010101009", "R1"));
    assertNotEquals(base, Idempotency.key("B-1", "merge", "010101001", "010101002", "R5"));
  }

  @Test
  void keyMatchesSha256OfFiveSegments() throws Exception {
    String raw = "B-1|merge|010101001|010101002|R1";
    String expected = hex(MessageDigest.getInstance("SHA-256")
        .digest(raw.getBytes(StandardCharsets.UTF_8)));
    assertEquals(expected, Idempotency.key("B-1", "merge", "010101001", "010101002", "R1"));
  }

  @Test
  void duplicateSubmit_returnsSameReceiptNumber() throws Exception {
    try (StubHisServer server = new StubHisServer()) {
      ChangeOrder order = SubmitFixtures.checked("B-1", "010101001", Action.MERGE, "010101002");
      OutboundClient client = new OutboundClient(server.baseUrl(), "test-token",
          HttpClient.newHttpClient());
      String expectedKey = OutboundClient.idempotencyKey(order);

      Receipt first = client.submit(order);
      Receipt second = client.submit(order);
      assertEquals(expectedKey, server.requests().get(0).header("Idempotency-Key"));
      assertEquals(expectedKey, server.requests().get(1).header("Idempotency-Key"));
      assertEquals(first.receiptNo(), second.receiptNo());
    }
  }

  private static String hex(byte[] bytes) {
    StringBuilder sb = new StringBuilder();
    for (byte b : bytes) {
      sb.append(String.format("%02x", b & 0xff));
    }
    return sb.toString();
  }
}
