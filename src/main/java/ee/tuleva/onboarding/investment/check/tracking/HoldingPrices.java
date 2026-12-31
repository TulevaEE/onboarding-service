package ee.tuleva.onboarding.investment.check.tracking;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.check.tracking.HoldingsAtNav.Line;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.PriceSnapshot;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.SecurityData;
import ee.tuleva.onboarding.investment.transaction.ExecutedPrice;
import ee.tuleva.onboarding.investment.transaction.ExecutedPriceSource;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class HoldingPrices {

  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");
  private static final Duration PRICE_CUTOFF_AFTER_NAV_CUTOFF = Duration.ofMinutes(5);
  private static final int NAV_REPORT_UNIT_SCALE = 3;
  private static final BigDecimal SOLD_UNITS_TOLERANCE_FOR_FILLS_ROUNDED_ONE_BY_ONE =
      new BigDecimal("0.000001");

  private final NavReportHoldings navReportHoldings;
  private final PositionPriceResolver positionPriceResolver;
  private final PublicHolidays publicHolidays;
  private final ExecutedPriceSource executedPriceSource;

  Function<String, PricePair> between(
      TulevaFund fund, LocalDate previousDate, LocalDate checkDate) {
    return between(
        fund,
        previousDate,
        checkDate,
        navReportHoldings.find(fund, checkDate),
        navReportHoldings.find(fund, previousDate));
  }

  Function<String, OpeningHoldingValuation> ofOpeningHoldings(
      TulevaFund fund, LocalDate previousDate, LocalDate checkDate) {
    var todayAtNav = navReportHoldings.find(fund, checkDate);
    var previousAtNav = navReportHoldings.find(fund, previousDate);
    var heldOnBothDays = between(fund, previousDate, checkDate, todayAtNav, previousAtNav);
    return isin ->
        todayAtNav
            .exitOf(isin, previousAtNav)
            .map(opening -> closingOf(fund, previousDate, checkDate, opening))
            .orElseGet(() -> heldOnBothDays.apply(isin));
  }

  private OpeningHoldingValuation closingOf(
      TulevaFund fund, LocalDate previousDate, LocalDate checkDate, Line opening) {
    var isin = Objects.requireNonNull(opening.isin());
    var sale = saleListedFor(fund, previousDate, checkDate, isin);
    if (sale == null || !sellsEveryOpeningUnit(sale, opening)) {
      var exit = new UnmatchedExit(isin, opening.quantity(), sale == null ? null : sale.quantity());
      log.warn(
          "Holding left the NAV report without a listed sale of all its units, holding the NAV report: fund={}, checkDate={}, {}",
          fund,
          checkDate,
          exit.describe());
      return exit;
    }
    return new PricePair(
        new PriceSnapshot(sale.price(), sale.tradeDate()), opening.priceSnapshot());
  }

  private @Nullable ExecutedPrice saleListedFor(
      TulevaFund fund, LocalDate previousDate, LocalDate checkDate, String isin) {
    try {
      return executedPriceSource
          .executedSellPricesByFundTradedSince(previousDate, checkDate)
          .getOrDefault(fund, Map.of())
          .get(isin);
    } catch (RuntimeException e) {
      log.error(
          "Custodian's trade list could not be read for a holding that left the NAV report: fund={}, checkDate={}, isin={}",
          fund,
          checkDate,
          isin,
          e);
      return null;
    }
  }

  private static boolean sellsEveryOpeningUnit(ExecutedPrice sale, Line opening) {
    var openingUnits = opening.quantity();
    if (openingUnits == null) {
      return false;
    }
    var soldUnitsAsTheNavReportListsThem =
        sale.quantity().setScale(NAV_REPORT_UNIT_SCALE, RoundingMode.HALF_UP);
    var allowance = openingUnits.multiply(SOLD_UNITS_TOLERANCE_FOR_FILLS_ROUNDED_ONE_BY_ONE);
    return soldUnitsAsTheNavReportListsThem.subtract(openingUnits).abs().compareTo(allowance) <= 0;
  }

  private Function<String, PricePair> between(
      TulevaFund fund,
      LocalDate previousDate,
      LocalDate checkDate,
      HoldingsAtNav todayAtNav,
      HoldingsAtNav previousAtNav) {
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
