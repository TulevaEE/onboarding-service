package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.R16BufferCover.Missing.NO_FUND_LIMIT;
import static ee.tuleva.onboarding.investment.epis.R16BufferCover.Missing.NO_RESERVE_SOFT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.epis.R16BufferCover.FitsTheBuffer;
import ee.tuleva.onboarding.investment.epis.R16BufferCover.NotComparable;
import ee.tuleva.onboarding.investment.epis.R16BufferCover.OverTheBuffer;
import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

@DataJpaTest
class R16BufferCheckIT {

  private static final LocalDate TODAY = LocalDate.of(2026, 12, 10);
  private static final LocalDate IN_FORCE = LocalDate.of(2026, 1, 1);

  @Autowired FundLimitRepository fundLimitRepository;

  private R16BufferCheck check() {
    return new R16BufferCheck(fundLimitRepository);
  }

  @Test
  void isOverTheBufferByThePartOfThePayoutBelowTheHardReserve() {
    limit(TUK75, IN_FORCE, "80000.00", "30000.00");

    assertThat(check().cover(TUK75, new BigDecimal("67644.26032364000"), TODAY))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new OverTheBuffer(
                new BigDecimal("17644.26032364000"),
                new R16BufferRoom(new BigDecimal("80000.00"), new BigDecimal("30000.00"))));
  }

  @Test
  void fitsTheBufferWhenThePayoutEqualsTheRoomAboveTheHardReserve() {
    limit(TUK75, IN_FORCE, "80000.00", "30000.00");

    assertThat(check().cover(TUK75, new BigDecimal("50000.00"), TODAY))
        .isEqualTo(new FitsTheBuffer());
  }

  @Test
  void usesTheLimitInForceTodayNotOneThatStartsLater() {
    limit(TUK75, IN_FORCE, "80000.00", "30000.00");
    limit(TUK75, TODAY.plusDays(1), "40000.00", "30000.00");

    assertThat(check().cover(TUK75, new BigDecimal("50000.00"), TODAY))
        .isEqualTo(new FitsTheBuffer());
  }

  @Test
  void isNotComparableWhenNoLimitIsInForce() {
    limit(TUK00, TODAY.plusDays(1), "80000.00", "30000.00");

    assertThat(check().cover(TUK00, new BigDecimal("100.00"), TODAY))
        .isEqualTo(new NotComparable(NO_FUND_LIMIT));
  }

  @Test
  void isNotComparableWhenTheLimitInForceHasNoReserveSoft() {
    limit(TUK00, IN_FORCE, null, "30000.00");

    assertThat(check().cover(TUK00, new BigDecimal("100.00"), TODAY))
        .isEqualTo(new NotComparable(NO_RESERVE_SOFT));
  }

  @Test
  void withoutAReserveHardTheWholePayoutIsOverTheBufferAsInTradePrep() {
    limit(TUK00, IN_FORCE, "80000.00", null);

    assertThat(check().cover(TUK00, new BigDecimal("100.00"), TODAY))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new OverTheBuffer(
                new BigDecimal("100.00"), new R16BufferRoom(new BigDecimal("80000.00"), null)));
  }

  private void limit(
      TulevaFund fund,
      LocalDate effectiveDate,
      @Nullable String reserveSoft,
      @Nullable String reserveHard) {
    fundLimitRepository.save(
        FundLimit.builder()
            .fund(fund)
            .effectiveDate(effectiveDate)
            .reserveSoft(reserveSoft == null ? null : new BigDecimal(reserveSoft))
            .reserveHard(reserveHard == null ? null : new BigDecimal(reserveHard))
            .build());
  }
}
