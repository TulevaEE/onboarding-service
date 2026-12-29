package ee.tuleva.onboarding.investment.check.limit;

import static ee.tuleva.onboarding.investment.check.limit.CheckType.*;
import static ee.tuleva.onboarding.investment.position.AccountType.*;
import static java.math.BigDecimal.ZERO;
import static java.time.temporal.ChronoUnit.DAYS;

import ee.tuleva.onboarding.investment.check.limit.LimitCheckRun.UnfilledGap;
import ee.tuleva.onboarding.investment.portfolio.*;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class LimitCheckService {

  private final Clock clock;
  private final FundPositionRepository fundPositionRepository;
  private final NavReportPositionProvider navReportPositionProvider;
  private final PositionLimitRepository positionLimitRepository;
  private final FundLimitRepository fundLimitRepository;
  private final LimitCheckEventWriter limitCheckEventWriter;
  private final PositionLimitChecker positionLimitChecker;
  private final ReserveLimitChecker reserveLimitChecker;
  private final FreeCashLimitChecker freeCashLimitChecker;
  private final TransactionOrderRepository transactionOrderRepository;
  private final LimitCheckEventRepository limitCheckEventRepository;

  Map<TulevaFund, List<LocalDate>> gapDates(int lookbackDays) {
    var today = LocalDate.now(clock);
    var from = today.minusDays(lookbackDays);
    var gaps = new LinkedHashMap<TulevaFund, List<LocalDate>>();

    for (var fund : TulevaFund.values()) {
      var alreadyChecked =
          Set.copyOf(limitCheckEventRepository.findDistinctCheckDates(fund, from, today));
      var missing =
          fundPositionRepository.findDistinctNavDatesByFundBetween(fund, from, today).stream()
              .filter(navDate -> !alreadyChecked.contains(navDate))
              .sorted()
              .toList();
      if (!missing.isEmpty()) {
        gaps.put(fund, missing);
      }
    }

    return gaps;
  }

  LimitCheckRun fillGaps(Map<TulevaFund, List<LocalDate>> gaps, int lookbackDays) {
    var today = LocalDate.now(clock);
    var results = new ArrayList<LimitCheckResult>();
    var unfilledGaps = new ArrayList<UnfilledGap>();

    gaps.forEach(
        (fund, dates) ->
            dates.forEach(
                checkDate -> {
                  try {
                    results.add(checkFund(fund, checkDate));
                  } catch (Exception e) {
                    log.error(
                        "Limit check gap fill failed: fund={}, checkDate={}", fund, checkDate, e);
                    unfilledGaps.add(
                        new UnfilledGap(
                            fund,
                            checkDate,
                            DAYS.between(checkDate, today),
                            checkDate.plusDays(lookbackDays)));
                  }
                }));

    return new LimitCheckRun(List.copyOf(results), List.of(), List.copyOf(unfilledGaps));
  }

  LimitCheckRun runChecks() {
    return runChecksForFunds(List.of(TulevaFund.values()));
  }

  LimitCheckRun runChecksForFunds(List<TulevaFund> funds) {
    return runChecksForFundsAsOf(funds, LocalDate.now(clock));
  }

  LimitCheckRun runChecksAsOf(LocalDate asOfDate) {
    return runChecksForFundsAsOf(List.of(TulevaFund.values()), asOfDate);
  }

  LimitCheckRun runChecksForFundsAsOf(List<TulevaFund> funds, LocalDate asOfDate) {
    var results = new ArrayList<LimitCheckResult>();
    var fundsNotChecked = new ArrayList<TulevaFund>();
    var errors = new ArrayList<Exception>();

    for (var fund : funds) {
      var latestDate = fundPositionRepository.findLatestNavDateByFundAndAsOfDate(fund, asOfDate);
      if (latestDate.isEmpty()) {
        log.warn("No position data for fund: fund={}, asOfDate={}", fund, asOfDate);
        fundsNotChecked.add(fund);
        continue;
      }

      var checkDate = latestDate.get();
      try {
        var result = checkFund(fund, checkDate);
        results.add(result);
      } catch (Exception e) {
        log.error("Limit check failed: fund={}, checkDate={}", fund, checkDate, e);
        fundsNotChecked.add(fund);
        errors.add(e);
      }
    }

    var run = new LimitCheckRun(List.copyOf(results), List.copyOf(fundsNotChecked));
    if (!errors.isEmpty()) {
      var combined =
          new LimitCheckPartialFailureException(
              "Limit check failed for %d fund(s)".formatted(errors.size()), run);
      errors.forEach(combined::addSuppressed);
      throw combined;
    }

    return run;
  }

  List<LimitCheckResult> backfillChecks(int daysBack) {
    var today = LocalDate.now(clock);
    var allResults = new ArrayList<LimitCheckResult>();

    for (int i = daysBack; i >= 0; i--) {
      var asOfDate = today.minusDays(i);
      try {
        allResults.addAll(runChecksAsOf(asOfDate).results());
      } catch (LimitCheckPartialFailureException e) {
        allResults.addAll(e.getPartialRun().results());
      }
    }

    return allResults;
  }

  LimitCheckResult checkFund(TulevaFund fund, LocalDate checkDate) {
    var custodianPositions =
        fundPositionRepository.findByNavDateAndFundAndAccountType(checkDate, fund, SECURITY);
    var navMarketValues = navReportPositionProvider.getSecurityMarketValues(fund, checkDate);
    var positions =
        custodianPositions.stream()
            .map(position -> copyValuedAsInTheNavReport(position, navMarketValues))
            .toList();

    var grossAssetValue = grossAssetValue(fund, checkDate);
    var cashTotal =
        sumMarketValues(
            fundPositionRepository.findByNavDateAndFundAndAccountType(checkDate, fund, CASH));
    var liabilityTotal =
        sumMarketValues(
                fundPositionRepository.findByNavDateAndFundAndAccountType(
                    checkDate, fund, LIABILITY))
            .add(
                sumMarketValues(
                    fundPositionRepository.findByNavDateAndFundAndAccountType(
                        checkDate, fund, FEE)));

    var positionLimits = positionLimitRepository.findLatestByFundAsOf(fund, checkDate);
    var fundLimit = fundLimitRepository.findLatestByFundAsOf(fund, checkDate).orElse(null);

    var positionBreaches =
        positionLimitChecker.check(fund, positions, grossAssetValue, positionLimits);
    var reserveBreach = reserveLimitChecker.check(fund, cashTotal, fundLimit);
    var pendingCashImpact = pendingCashImpact(fund, checkDate);
    var freeCashBreach =
        freeCashLimitChecker.check(fund, cashTotal, liabilityTotal, pendingCashImpact, fundLimit);

    limitCheckEventWriter.replaceEvents(
        fund,
        checkDate,
        List.of(
            event(fund, checkDate, positionBreaches, grossAssetValue),
            event(fund, checkDate, RESERVE, reserveBreach),
            event(fund, checkDate, FREE_CASH, freeCashBreach)));

    return new LimitCheckResult(fund, checkDate, positionBreaches, reserveBreach, freeCashBreach);
  }

  private FundPosition copyValuedAsInTheNavReport(
      FundPosition position, Map<String, BigDecimal> navMarketValues) {
    var navValue = navMarketValues.get(position.getAccountId());
    return navValue == null ? position : position.toBuilder().marketValue(navValue).build();
  }

  private BigDecimal grossAssetValue(TulevaFund fund, LocalDate checkDate) {
    var grossAssetValue =
        navReportPositionProvider
            .getGrossAssetValue(fund, checkDate)
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "No published NAV report to measure the position limits against:"
                            + " fund=%s, checkDate=%s".formatted(fund, checkDate)));
    if (grossAssetValue.signum() <= 0) {
      throw new IllegalStateException(
          "Gross asset value is not positive, so no position share can be measured:"
              + " fund=%s, checkDate=%s, grossAssetValue=%s"
                  .formatted(fund, checkDate, grossAssetValue.toPlainString()));
    }
    return grossAssetValue;
  }

  private BigDecimal pendingCashImpact(TulevaFund fund, LocalDate checkDate) {
    var createdBefore = checkDate.plusDays(1).atTime(LocalTime.MIDNIGHT).toInstant(ZoneOffset.UTC);
    return transactionOrderRepository
        .findUnsettledOrdersAsOf(fund, checkDate, createdBefore)
        .stream()
        .map(this::signedCashImpact)
        .reduce(ZERO, BigDecimal::add);
  }

  private BigDecimal signedCashImpact(TransactionOrder order) {
    var amount = order.getOrderAmount();
    if (amount == null) {
      return ZERO;
    }
    return order.getTransactionType() == TransactionType.BUY ? amount : amount.negate();
  }

  private BigDecimal sumMarketValues(List<FundPosition> positions) {
    return positions.stream()
        .map(FundPosition::getMarketValue)
        .filter(Objects::nonNull)
        .reduce(ZERO, BigDecimal::add);
  }

  private LimitCheckEvent event(
      TulevaFund fund,
      LocalDate checkDate,
      List<PositionBreach> breaches,
      BigDecimal grossAssetValue) {
    var hasBreaches = breaches.stream().anyMatch(b -> b.severity() != BreachSeverity.OK);

    return event(
        fund,
        checkDate,
        POSITION,
        hasBreaches,
        Map.of("breaches", breaches, "grossAssetValue", grossAssetValue));
  }

  private LimitCheckEvent event(
      TulevaFund fund, LocalDate checkDate, CheckType checkType, @Nullable ReserveBreach breach) {
    return event(
        fund,
        checkDate,
        checkType,
        breach != null && breach.severity() != BreachSeverity.OK,
        breach != null ? Map.of("breach", breach) : Map.of());
  }

  private LimitCheckEvent event(
      TulevaFund fund, LocalDate checkDate, CheckType checkType, @Nullable FreeCashBreach breach) {
    return event(
        fund,
        checkDate,
        checkType,
        breach != null && breach.severity() != BreachSeverity.OK,
        breach != null ? Map.of("breach", breach) : Map.of());
  }

  private LimitCheckEvent event(
      TulevaFund fund,
      LocalDate checkDate,
      CheckType checkType,
      boolean breachesFound,
      Map<String, Object> result) {
    return LimitCheckEvent.builder()
        .fund(fund)
        .checkDate(checkDate)
        .checkType(checkType)
        .breachesFound(breachesFound)
        .result(result)
        .build();
  }
}
