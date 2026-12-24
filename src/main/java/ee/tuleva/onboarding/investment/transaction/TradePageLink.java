package ee.tuleva.onboarding.investment.transaction;

import org.jspecify.annotations.Nullable;

public final class TradePageLink {

  public static final String URL_PROPERTY = "${investment-operations.trade-page-url:#{null}}";

  private TradePageLink() {}

  public static String below(String message, @Nullable String tradePageUrl) {
    if (tradePageUrl == null || tradePageUrl.isBlank()) {
      return message;
    }
    return message + "\nTehingukorraldused: " + tradePageUrl;
  }
}
