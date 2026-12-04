package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.KidTransactionCostFigure.ANNEX_VI_P21_AVERAGE_OVER_HALF_YEARS;
import static java.time.temporal.ChronoUnit.MONTHS;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class TransactionCostService {

  private static final int MONTHS_IN_A_HALF_YEAR = 6;

  private final KidFunds kidFunds;
  private final TradeCostReader tradeCostReader;
  private final AverageNetAssets averageNetAssets;
  private final TransactionCostRepository repository;
  private final Clock clock;

  StoredTransactionCost calculateAndStoreActual(TulevaFund fund, LocalDate from, LocalDate to) {
    refuseUnlessCalculable(fund, from, to);
    var trades = tradeCostReader.read(fund, from, to);
    return store(fund, period(fund, trades, from, to), null, trades);
  }

  StoredTransactionCost calculateAndStoreKidFigure(TulevaFund fund, LocalDate dataDate) {
    var launch = fund.getInceptionDate();
    refuseUnlessCalculable(fund, launch, dataDate);
    var actualTo = annexVIP21AEndOfTheFullHalfYears(fund, launch, dataDate);
    var trades = tradeCostReader.read(fund, launch, dataDate);
    var sinceLaunch = period(fund, trades, launch, dataDate);
    var figure =
        new KidTransactionCostFigure(
            period(fund, trades, launch, actualTo),
            sinceLaunch.annualisedTurnover(),
            trades.estimatedCostPerTradedValue(
                launch, actualTo, lastYearFrom(launch, dataDate), dataDate));
    return store(fund, sinceLaunch, figure, trades);
  }

  private PeriodTransactionCost period(
      TulevaFund fund, TradeCosts trades, LocalDate from, LocalDate to) {
    var average =
        averageNetAssets
            .overPublishedNavDates(fund, from, to)
            .orElseThrow(
                () ->
                    new KidCalculationRefusedException(
                        "No published NAV to average the net assets over: fund=%s, from=%s, to=%s"
                            .formatted(fund, from, to)));
    return trades.over(from, to, average);
  }

  private StoredTransactionCost store(
      TulevaFund fund,
      PeriodTransactionCost period,
      @Nullable KidTransactionCostFigure figure,
      TradeCosts trades) {
    var stored = repository.save(fund, period, figure, trades.trades(), clock.instant());
    log.info(
        "KID transaction cost stored: fund={}, id={}, kind={}, from={}, to={}, trades={}",
        fund,
        stored.id(),
        stored.kind(),
        period.from(),
        period.to(),
        stored.trades().size());
    return stored;
  }

  private void refuseUnlessCalculable(TulevaFund fund, LocalDate from, LocalDate to) {
    if (!kidFunds.funds().containsKey(fund)) {
      throw new InvalidKidRequestException("No KID for the fund: fund=" + fund);
    }
    if (from.isBefore(fund.getInceptionDate())) {
      throw new InvalidKidRequestException(
          "Period starts before the fund was launched: fund=%s, from=%s, launch=%s"
              .formatted(fund, from, fund.getInceptionDate()));
    }
    if (from.isAfter(to)) {
      throw new InvalidKidRequestException(
          "Period ends before it starts: from=%s, to=%s".formatted(from, to));
    }
    if (!to.isBefore(KidCalendar.today(clock))) {
      throw new InvalidKidRequestException(
          "Period has not ended yet: to=%s, today=%s".formatted(to, KidCalendar.today(clock)));
    }
  }

  private static LocalDate annexVIP21AEndOfTheFullHalfYears(
      TulevaFund fund, LocalDate launch, LocalDate dataDate) {
    var fullHalfYears = MONTHS.between(launch, dataDate.plusDays(1)) / MONTHS_IN_A_HALF_YEAR;
    if (fullHalfYears == 0) {
      throw new KidCalculationRefusedException(
          "No full half-year of trading yet: fund=%s, launch=%s, dataDate=%s"
              .formatted(fund, launch, dataDate));
    }
    if (fullHalfYears >= ANNEX_VI_P21_AVERAGE_OVER_HALF_YEARS) {
      throw new KidCalculationRefusedException(
          ("Three years of trading: the KID takes the three-year average of actual costs"
                  + " (Annex VI p 7), which is not built: fund=%s, launch=%s, dataDate=%s")
              .formatted(fund, launch, dataDate));
    }
    return launch.plusMonths(fullHalfYears * MONTHS_IN_A_HALF_YEAR).minusDays(1);
  }

  private static LocalDate lastYearFrom(LocalDate launch, LocalDate dataDate) {
    var aYearBack = dataDate.minusYears(1).plusDays(1);
    return aYearBack.isBefore(launch) ? launch : aYearBack;
  }
}
