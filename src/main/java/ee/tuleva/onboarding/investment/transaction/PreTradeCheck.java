package ee.tuleva.onboarding.investment.transaction;

public enum PreTradeCheck {
  DISTANCE_FROM_MODEL("C1"),
  LIMITS("C2"),
  CASH_AFTER_TRADES("C3"),
  SETTLEMENT_TIMING("C4"),
  ORDER_SIZE("C5"),
  VENUE_AND_ORDER_TYPE("C6"),
  DUPLICATES("C7");

  private final String code;

  PreTradeCheck(String code) {
    this.code = code;
  }

  public String code() {
    return code;
  }
}
