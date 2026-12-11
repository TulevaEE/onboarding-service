package ee.tuleva.onboarding.investment.epis;

import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class R16BufferRoomTest {

  private final R16BufferRoom buffer =
      new R16BufferRoom(new BigDecimal("800000"), new BigDecimal("500000"));

  @Test
  void theRoomIsTheCashBufferAboveTheHardReserve() {
    assertThat(buffer.room()).isEqualByComparingTo("300000");
  }

  @Test
  void aPayoutThatFitsInTheRoomLeavesNothingBelowTheHardReserve() {
    assertThat(buffer.belowTheHardReserve(new BigDecimal("300000"))).isEqualByComparingTo(ZERO);
  }

  @Test
  void withoutAHardReserveThereIsNoRoomSoTheWholePayoutCounts() {
    R16BufferRoom noHardReserve = new R16BufferRoom(new BigDecimal("800000"), null);

    assertThat(noHardReserve.belowTheHardReserve(new BigDecimal("1200.50")))
        .isEqualByComparingTo("1200.50");
  }

  @Test
  void aPayoutLargerThanTheRoomGoesBelowTheHardReserveByTheExcess() {
    assertThat(buffer.belowTheHardReserve(new BigDecimal("367644.26")))
        .isEqualByComparingTo("67644.26");
  }
}
