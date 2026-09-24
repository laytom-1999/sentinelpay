package io.sentinelpay.funds;

/** Minimal account semantics required by deposits and the later withdrawal plan. */
public enum LedgerAccountType {
  ASSET_CLEARING,
  MERCHANT_AVAILABLE,
  MERCHANT_FROZEN;

  public boolean merchantScoped() {
    return this != ASSET_CLEARING;
  }
}
