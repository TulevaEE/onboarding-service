package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.epis.PevaRavaPhase.DONE;
import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.PEVA_DEADLINE_MISS;
import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.REBALANCE_GAP;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static java.util.Comparator.naturalOrder;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings;
import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.SettlementDateCalculator;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SettlementTimingWarningService {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);
  private static final List<TulevaFund> PEVA_RAVA_FUNDS =
      List.of(TulevaFund.TUK75, TulevaFund.TUK00);

  private final PevaRavaPeriodService periodService;
  private final SettlementDateCalculator settlementDateCalculator;
  private final ModelPortfolioAllocationRepository allocationRepository;
  private final InstrumentTradingSettings tradingSettings;
  private final Clock clock;

  public List<SettlementTimingWarning> activeWarnings() {
    var placedNow = clock.instant();
    return periodService
        .getCurrentPeriod(dateOf(placedNow))
        .map(
            period ->
                PEVA_RAVA_FUNDS.stream()
                    .flatMap(fund -> warningsForFund(period, fund, placedNow).stream())
                    .toList())
        .orElse(List.of());
  }

  public List<SettlementTimingWarning> activeWarnings(TulevaFund fund) {
    if (!PEVA_RAVA_FUNDS.contains(fund)) {
      return List.of();
    }
    var placedNow = clock.instant();
    return periodService
        .getCurrentPeriod(dateOf(placedNow))
        .map(period -> warningsForFund(period, fund, placedNow))
        .orElse(List.of());
  }

  public List<SettlementTimingWarning> warningsForOrders(
      TulevaFund fund,
      Collection<String> fundSaleIsins,
      Collection<String> etfSaleIsins,
      Collection<String> etfPurchaseIsins) {
    var placedNow = clock.instant();
    Optional<LocalDate> slowestFundSale = slowest(fundSaleIsins, FUND, placedNow);
    Optional<LocalDate> slowestSale =
        Stream.of(slowestFundSale, slowest(etfSaleIsins, ETF, placedNow))
            .flatMap(Optional::stream)
            .max(naturalOrder());
    List<SettlementTimingWarning> warnings = new ArrayList<>();
    slowestSale.ifPresent(
        saleDate ->
            executionDateInAnActiveCycle(fund, placedNow)
                .filter(saleDate::isAfter)
                .ifPresent(execDate -> warnings.add(deadlineMiss(fund, saleDate, execDate))));
    slowestFundSale.ifPresent(
        fundSaleDate ->
            etfPurchaseIsins.stream()
                .map(isin -> settlementDateCalculator.calculateSettlementDate(placedNow, ETF, isin))
                .min(naturalOrder())
                .filter(fundSaleDate::isAfter)
                .ifPresent(
                    etfBuyDate -> warnings.add(rebalanceGap(fund, fundSaleDate, etfBuyDate))));
    return warnings;
  }

  public Set<String> salesSettlingAfter(
      LocalDate date, Collection<String> fundSaleIsins, Collection<String> etfSaleIsins) {
    var placedNow = clock.instant();
    return Stream.concat(
            settlingAfter(date, fundSaleIsins, FUND, placedNow),
            settlingAfter(date, etfSaleIsins, ETF, placedNow))
        .collect(toSet());
  }

  private Stream<String> settlingAfter(
      LocalDate date, Collection<String> isins, InstrumentType instrumentType, Instant placedNow) {
    return isins.stream()
        .filter(
            isin ->
                settlementDateCalculator
                    .calculateSettlementDate(placedNow, instrumentType, isin)
                    .isAfter(date));
  }

  private Optional<LocalDate> slowest(
      Collection<String> isins, InstrumentType instrumentType, Instant placedNow) {
    return isins.stream()
        .map(
            isin ->
                settlementDateCalculator.calculateSettlementDate(placedNow, instrumentType, isin))
        .max(naturalOrder());
  }

  private Optional<LocalDate> executionDateInAnActiveCycle(TulevaFund fund, Instant placedNow) {
    if (!PEVA_RAVA_FUNDS.contains(fund)) {
      return Optional.empty();
    }
    return periodService
        .getCurrentPeriod(dateOf(placedNow))
        .filter(period -> period.phase() != DONE)
        .filter(period -> !dateOf(placedNow).isAfter(period.cycle().execDate()))
        .filter(period -> period.timelineFor(fund).dActive())
        .map(period -> period.cycle().execDate());
  }

  private List<SettlementTimingWarning> warningsForFund(
      PevaRavaPeriod period, TulevaFund fund, Instant placedNow) {
    LocalDate execDate = period.cycle().execDate();
    if (period.phase() == DONE || dateOf(placedNow).isAfter(execDate)) {
      return List.of();
    }
    if (!period.timelineFor(fund).dActive()) {
      return List.of();
    }
    var model = allocationRepository.findLatestByFundAsOf(fund, dateOf(placedNow));
    return worstFundSellSettlementDate(model, placedNow)
        .map(
            sellSettlementDate ->
                fundWarnings(model, fund, placedNow, sellSettlementDate, execDate))
        .orElse(List.of());
  }

  private List<SettlementTimingWarning> fundWarnings(
      List<ModelPortfolioAllocation> model,
      TulevaFund fund,
      Instant placedNow,
      LocalDate sellSettlementDate,
      LocalDate execDate) {
    List<SettlementTimingWarning> warnings = new ArrayList<>();
    if (sellSettlementDate.isAfter(execDate)) {
      warnings.add(deadlineMiss(fund, sellSettlementDate, execDate));
    }
    if (!holdsAnEtf(model)) {
      return warnings;
    }
    LocalDate etfBuySettlementDate =
        settlementDateCalculator.calculateSettlementDate(placedNow, ETF, fund.getIsin());
    if (sellSettlementDate.isAfter(etfBuySettlementDate)) {
      warnings.add(rebalanceGap(fund, sellSettlementDate, etfBuySettlementDate));
    }
    return warnings;
  }

  private static SettlementTimingWarning deadlineMiss(
      TulevaFund fund, LocalDate sellSettlementDate, LocalDate execDate) {
    return new SettlementTimingWarning(
        PEVA_DEADLINE_MISS,
        fund,
        sellSettlementDate,
        execDate,
        "Sell placed today settles after PEVA/RAVA execution: fund="
            + fund.getCode()
            + ", sellSettlementDate="
            + sellSettlementDate
            + ", execDate="
            + execDate);
  }

  private static SettlementTimingWarning rebalanceGap(
      TulevaFund fund, LocalDate sellSettlementDate, LocalDate etfBuySettlementDate) {
    return new SettlementTimingWarning(
        REBALANCE_GAP,
        fund,
        sellSettlementDate,
        etfBuySettlementDate,
        "FUND sell settles after same-day ETF buy: fund="
            + fund.getCode()
            + ", sellSettlementDate="
            + sellSettlementDate
            + ", etfBuySettlementDate="
            + etfBuySettlementDate);
  }

  private boolean holdsAnEtf(List<ModelPortfolioAllocation> model) {
    return model.stream().anyMatch(allocation -> isOfType(allocation, ETF));
  }

  private boolean isOfType(ModelPortfolioAllocation allocation, InstrumentType type) {
    String isin = allocation.getIsin();
    return isin != null && tradingSettings.knownTypeOf(isin).filter(type::equals).isPresent();
  }

  private Optional<LocalDate> worstFundSellSettlementDate(
      List<ModelPortfolioAllocation> model, Instant placedNow) {
    return model.stream()
        .filter(allocation -> isOfType(allocation, FUND))
        .map(ModelPortfolioAllocation::getIsin)
        .filter(Objects::nonNull)
        .map(isin -> settlementDateCalculator.calculateSettlementDate(placedNow, FUND, isin))
        .max(naturalOrder());
  }

  private LocalDate dateOf(Instant instant) {
    return LocalDate.ofInstant(instant, TALLINN);
  }
}
