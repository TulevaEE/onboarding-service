package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.R16BufferCover.Missing.NO_FUND_LIMIT;
import static ee.tuleva.onboarding.investment.epis.R16BufferCover.Missing.NO_RESERVE_HARD;
import static ee.tuleva.onboarding.investment.epis.R16BufferCover.Missing.NO_RESERVE_SOFT;

import ee.tuleva.onboarding.investment.epis.R16BufferCover.FitsTheBuffer;
import ee.tuleva.onboarding.investment.epis.R16BufferCover.NotComparable;
import ee.tuleva.onboarding.investment.epis.R16BufferCover.OverTheBuffer;
import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class R16BufferCheck {

  private final FundLimitRepository fundLimitRepository;

  R16BufferCover cover(TulevaFund fund, BigDecimal payout, LocalDate today) {
    Optional<FundLimit> limit = fundLimitRepository.findLatestByFundAsOf(fund, today);
    if (limit.isEmpty()) {
      return new NotComparable(NO_FUND_LIMIT);
    }
    BigDecimal reserveSoft = limit.get().getReserveSoft();
    if (reserveSoft == null) {
      return new NotComparable(NO_RESERVE_SOFT);
    }
    BigDecimal reserveHard = limit.get().getReserveHard();
    if (reserveHard == null) {
      return new NotComparable(NO_RESERVE_HARD);
    }
    R16BufferRoom buffer = new R16BufferRoom(reserveSoft, reserveHard);
    BigDecimal belowTheHardReserve = buffer.belowTheHardReserve(payout);
    if (belowTheHardReserve.signum() == 0) {
      return new FitsTheBuffer();
    }
    return new OverTheBuffer(belowTheHardReserve, buffer.room());
  }
}
