package com.chaosforge.dictaudit.submit;

import java.time.Instant;
import java.util.Objects;

/** 出站回执：receipt_no / status / review_url / accepted_at（HTTP 409 复用原回执号）。 */
public final class Receipt {
  private final String receiptNo;
  private final String status;
  private final String reviewUrl;
  private final Instant acceptedAt;

  public Receipt(String receiptNo, String status, String reviewUrl, Instant acceptedAt) {
    this.receiptNo = Objects.requireNonNull(receiptNo, "receiptNo 不能为空");
    this.status = status == null ? "" : status;
    this.reviewUrl = reviewUrl == null ? "" : reviewUrl;
    this.acceptedAt = acceptedAt;
  }
  public String receiptNo() { return receiptNo; }
  public String status() { return status; }
  public String reviewUrl() { return reviewUrl; }
  public Instant acceptedAt() { return acceptedAt; }
}
