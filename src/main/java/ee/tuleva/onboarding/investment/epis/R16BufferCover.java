package ee.tuleva.onboarding.investment.epis;

import java.math.BigDecimal;

sealed interface R16BufferCover {

  record FitsTheBuffer() implements R16BufferCover {}

  record OverTheBuffer(BigDecimal belowTheHardReserve, R16BufferRoom buffer)
      implements R16BufferCover {}

  record NotComparable(Missing missing) implements R16BufferCover {}

  enum Missing {
    NO_FUND_LIMIT("fondi limiidid puuduvad"),
    NO_RESERVE_SOFT("reserve_soft puudub");

    private final String text;

    Missing(String text) {
      this.text = text;
    }

    String text() {
      return text;
    }
  }
}
