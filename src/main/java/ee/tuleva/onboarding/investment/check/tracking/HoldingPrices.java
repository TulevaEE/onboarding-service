package ee.tuleva.onboarding.investment.check.tracking;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.PriceSnapshot;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.SecurityData;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class HoldingPrices {

  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");
  private static final Duration PRICE_CUTOFF_AFTER_NAV_CUTOFF = Duration.ofMinutes(5);

  private final NavReportHoldings navReportHoldings;
  private final PositionPriceResolver positionPriceResolver;
  private final PublicHolidays publicHolidays;

  Function<String, PricePair> between(
      TulevaFund fund, LocalDate previousDate, LocalDate checkDate) {
    var todayAtNav = navReportHoldings.find(fund, checkDate);
    var previousAtNav = navReportHoldings.find(fund, previousDate);
    return isin -> {
      var today = todayAtNav.priceOf(isin);
      var previous = previousAtNav.priceOf(isin);
      if (today.isPresent() && previous.isPresent()) {
        return new PricePair(today.get(), previous.get());
      }
      log.warn(
          "Tracking check prices a holding from the price feed on both days, the NAV report does not price it on both: fund={}, previousDate={}, checkDate={}, isin={}",
          fund,
          previousDate,
          checkDate,
          isin);
      return new PricePair(
          fromThePriceFeed(fund, checkDate, isin), fromThePriceFeed(fund, previousDate, isin));
    };
  }

  private PriceSnapshot fromThePriceFeed(TulevaFund fund, LocalDate navDate, String isin) {
    var resolved =
        positionPriceResolver
            .resolve(isin, navDate, priceFeedCutoff(fund, navDate))
            .filter(price -> price.validationStatus() == ValidationStatus.OK)
            .orElse(null);
    return resolved == null
        ? new PriceSnapshot(null, null)
        : new PriceSnapshot(resolved.usedPrice(), resolved.priceDate());
  }

  private Instant priceFeedCutoff(TulevaFund fund, LocalDate navDate) {
    var calculationDate = publicHolidays.nextWorkingDay(navDate);
    return calculationDate
        .atTime(fund.getNavCutoffTime())
        .atZone(ESTONIAN_ZONE)
        .toInstant()
        .plus(PRICE_CUTOFF_AFTER_NAV_CUTOFF);
  }

  static void warnOnMisalignedPriceDates(
      TulevaFund fund, LocalDate checkDate, LocalDate previousDate, List<SecurityData> securities) {
    var misalignedSecurities =
        securities.stream()
            .filter(s -> s.modelWeight().signum() > 0)
            .filter(
                s ->
                    SecurityDataBuilder.isStaleDate(s.today(), checkDate)
                        || SecurityDataBuilder.isStaleDate(s.previous(), previousDate))
            .map(
                s ->
                    "%s[today=%s, prev=%s]"
                        .formatted(s.isin(), s.today().date(), s.previous().date()))
            .toList();
    if (!misalignedSecurities.isEmpty()) {
      log.warn(
          "Benchmark price dates misaligned (may inflate MODEL_PORTFOLIO TD, no behavior change): fund={}, checkDate={}, previousDate={}, securities={}",
          fund,
          checkDate,
          previousDate,
          misalignedSecurities);
    }
  }
}
