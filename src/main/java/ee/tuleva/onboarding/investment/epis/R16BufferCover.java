package ee.tuleva.onboarding.investment.epis;

import java.math.BigDecimal;

sealed interface R16BufferCover {

  record FitsTheBuffer() implements R16BufferCover {}

  record OverTheBuffer(BigDecimal belowTheHardReserve, BigDecimal room)
      implements R16BufferCover {}

  record NotComparable(Missing missing) implements R16BufferCover {}

  enum Missing {
    NO_FUND_LIMIT("fondi limiidid puuduvad"),
    NO_RESERVE_SOFT("reserve_soft puudub"),
    NO_RESERVE_HARD("reserve_hard puudub");

    private final String text;

    Missing(String text) {
      this.text = text;
    }

    String text() {
      return text;
    }
  }
}
