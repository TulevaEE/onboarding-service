package ee.tuleva.onboarding.investment.kid;

import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;

import ee.tuleva.onboarding.savings.FundNavQueryService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class AverageNetAssets {

  private static final int SCALE = 8;

  private final FundNavQueryService fundNavQueryService;

  Optional<BigDecimal> overPublishedNavDates(TulevaFund fund, LocalDate from, LocalDate to) {
    var navDates = fundNavQueryService.findPublishedNavDatesBetween(fund.getCode(), from, to);
    if (navDates.isEmpty()) {
      return Optional.empty();
    }
    var total =
        navDates.stream().map(navDate -> netAssetsOn(fund, navDate)).reduce(ZERO, BigDecimal::add);
    return Optional.of(total.divide(BigDecimal.valueOf(navDates.size()), SCALE, HALF_UP));
  }

  private BigDecimal netAssetsOn(TulevaFund fund, LocalDate navDate) {
    var netAssets = fundNavQueryService.findAum(fund.getCode(), navDate);
    if (netAssets.signum() <= 0) {
      throw new KidCalculationRefusedException(
          "Published NAV without net assets: fund=%s, navDate=%s, netAssets=%s"
              .formatted(fund, navDate, netAssets));
    }
    return netAssets;
  }
}
