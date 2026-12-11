package ee.tuleva.onboarding.investment.epis;

import static java.math.BigDecimal.ZERO;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

public record R16BufferRoom(BigDecimal reserveSoft, @Nullable BigDecimal reserveHard) {

  public BigDecimal room() {
    return reserveHard == null ? ZERO : reserveSoft.subtract(reserveHard);
  }

  public BigDecimal belowTheHardReserve(BigDecimal payout) {
    return ZERO.max(payout.subtract(room()));
  }
}
