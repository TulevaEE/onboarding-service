package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_UNITS_OUTSTANDING;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;

import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.ledger.LedgerService;
import ee.tuleva.onboarding.ledger.NavLedgerRepository;
import ee.tuleva.onboarding.savings.NavFeeBackfill;
import ee.tuleva.onboarding.savings.fund.nav.NavCalculationResult.SecurityDetail;
import ee.tuleva.onboarding.savings.fund.nav.components.*;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class NavCalculationService implements NavFeeBackfill {

  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");

  private final NavPositions navPositions;
  private final PublicHolidays publicHolidays;
  private final LedgerService ledgerService;
  private final NavLedgerRepository navLedgerRepository;
  private final SecuritiesValueComponent securitiesValueComponent;
  private final CashPositionComponent cashPositionComponent;
  private final ReceivablesComponent receivablesComponent;
  private final PayablesComponent payablesComponent;
  private final SubscriptionsComponent subscriptionsComponent;
  private final RedemptionsComponent redemptionsComponent;
  private final BlackrockAdjustmentComponent blackrockAdjustmentComponent;
  private final NavFees navFees;
  private final Clock clock;

  @Transactional
  public NavCalculationResult calculate(
      TulevaFund fund, LocalDate calculationDate, NavPriceMoment priceMoment) {
    log.info("Starting NAV calculation: fund={}, date={}", fund, calculationDate);

    LocalDate positionReportDate = getPositionReportDate(fund, calculationDate);
    if (positionReportDate == null) {
      throw new IllegalStateException(
          "No position report found: fund=" + fund + ", date=" + calculationDate);
    }

    Instant cutoff =
        calculationDate.atTime(fund.getNavCutoffTime()).atZone(ESTONIAN_ZONE).toInstant();
    Instant priceCutoff = priceMoment.priceCutoff(cutoff);

    NavComponentContext context =
        NavComponentContext.builder()
            .fund(fund)
            .calculationDate(calculationDate)
            .positionReportDate(positionReportDate)
            .priceDate(positionReportDate)
            .cutoff(cutoff)
            .priceCutoff(priceCutoff)
            .build();

    BigDecimal securitiesValue = securitiesValueComponent.calculate(context);
    BigDecimal cashPosition = cashPositionComponent.calculate(context);
    BigDecimal receivables = receivablesComponent.calculate(context);
    BigDecimal payables = payablesComponent.calculate(context);
    BigDecimal pendingSubscriptions = subscriptionsComponent.calculate(context);
    BigDecimal blackrockAdjustment = blackrockAdjustmentComponent.calculate(context);

    BigDecimal unitsOutstanding = getUnitsOutstanding(fund, calculationDate);
    context.setUnitsOutstanding(unitsOutstanding);

    BigDecimal pendingRedemptions = ZERO;
    if (unitsOutstanding.signum() > 0) {
      pendingRedemptions = redemptionsComponent.calculate(context);
    }

    BigDecimal feeBaseValue =
        feeBaseValue(
            securitiesValue,
            cashPosition,
            receivables,
            pendingSubscriptions,
            blackrockAdjustment,
            payables,
            pendingRedemptions);
    NavFeeResult fees =
        navFees.calculateFeesForNav(
            fund, positionReportDate, feeBaseValue, context.getSecurityPrices());
    BigDecimal managementFeeAccrual = fees.managementFeeAccrual();
    BigDecimal depotFeeAccrual = fees.depotFeeAccrual();

    BigDecimal aum =
        calculateAum(
            securitiesValue,
            cashPosition,
            receivables,
            payables,
            pendingSubscriptions,
            pendingRedemptions,
            managementFeeAccrual,
            depotFeeAccrual,
            blackrockAdjustment);
    BigDecimal navPerUnit = calculateNavPerUnit(aum, unitsOutstanding, fund);

    NavCalculationResult result =
        NavCalculationResult.builder()
            .fund(fund)
            .calculationDate(calculationDate)
            .securitiesValue(securitiesValue)
            .cashPosition(cashPosition)
            .receivables(receivables)
            .pendingSubscriptions(pendingSubscriptions)
            .pendingRedemptions(pendingRedemptions)
            .managementFeeAccrual(managementFeeAccrual)
            .depotFeeAccrual(depotFeeAccrual)
            .payables(payables)
            .blackrockAdjustment(blackrockAdjustment)
            .aum(aum)
            .unitsOutstanding(unitsOutstanding)
            .navPerUnit(navPerUnit)
            .positionReportDate(positionReportDate)
            .priceDate(positionReportDate)
            .calculatedAt(Instant.now(clock))
            .securitiesDetail(buildSecuritiesDetail(context))
            .build();

    validateResult(result);

    log.info(
        "Completed NAV calculation: fund={}, date={}, aum={}, navPerUnit={}",
        fund,
        calculationDate,
        aum,
        navPerUnit);

    return result;
  }

  public static LocalDate expectedPositionReportDate(
      TulevaFund fund, LocalDate calculationDate, PublicHolidays publicHolidays) {
    return calculationDate.equals(fund.getInceptionDate())
        ? calculationDate
        : publicHolidays.previousWorkingDay(calculationDate);
  }

  private @Nullable LocalDate getPositionReportDate(TulevaFund fund, LocalDate calculationDate) {
    LocalDate expectedDate = expectedPositionReportDate(fund, calculationDate, publicHolidays);
    LocalDate actual =
        navPositions.findLatestNavDateByFundAndAsOfDate(fund, expectedDate).orElse(null);
    if (actual != null && !actual.equals(expectedDate)) {
      throw new IllegalStateException(
          "Position data missing: fund="
              + fund
              + ", expected="
              + expectedDate
              + ", latest="
              + actual);
    }
    return actual;
  }

  private BigDecimal getUnitsOutstanding(TulevaFund fund, LocalDate calculationDate) {
    Instant cutoff =
        calculationDate.atTime(fund.getNavCutoffTime()).atZone(ESTONIAN_ZONE).toInstant();
    var account = ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, fund);
    BigDecimal balance = account.getBalanceAt(cutoff);
    if (balance.signum() < 0) {
      throw new IllegalStateException(
          "FUND_UNITS_OUTSTANDING should be positive, but was: " + balance);
    }
    return balance;
  }

  private BigDecimal calculateAum(
      BigDecimal securitiesValue,
      BigDecimal cashPosition,
      BigDecimal receivables,
      BigDecimal payables,
      BigDecimal pendingSubscriptions,
      BigDecimal pendingRedemptions,
      BigDecimal managementFeeAccrual,
      BigDecimal depotFeeAccrual,
      BigDecimal blackrockAdjustment) {

    BigDecimal assets =
        securitiesValue
            .add(cashPosition)
            .add(receivables)
            .add(pendingSubscriptions)
            .add(blackrockAdjustment.max(ZERO));

    BigDecimal liabilities =
        payables
            .add(pendingRedemptions)
            .add(managementFeeAccrual)
            .add(depotFeeAccrual)
            .add(blackrockAdjustment.min(ZERO).negate());

    return assets.subtract(liabilities);
  }

  private BigDecimal calculateNavPerUnit(
      BigDecimal aum, BigDecimal unitsOutstanding, TulevaFund fund) {
    if (unitsOutstanding.signum() == 0) {
      return BigDecimal.ONE;
    }
    return aum.divide(unitsOutstanding, fund.getNavScale(), HALF_UP);
  }

  private List<SecurityDetail> buildSecuritiesDetail(NavComponentContext context) {
    return new TreeMap<>(
            navLedgerRepository.getSecuritiesUnitBalancesAt(context.getCutoff(), context.getFund()))
        .entrySet().stream()
            .map(
                entry -> {
                  String isin = entry.getKey();
                  BigDecimal units = entry.getValue();
                  ResolvedPrice resolvedPrice =
                      Optional.ofNullable(context.getSecurityPrices().get(isin))
                          .orElseThrow(
                              () ->
                                  new IllegalStateException(
                                      "Price not resolved: fund="
                                          + context.getFund()
                                          + ", isin="
                                          + isin
                                          + ", priceDate="
                                          + context.getPriceDate()));
                  BigDecimal price = resolvedPrice.usedPrice();
                  BigDecimal marketValue = units.multiply(price).setScale(2, HALF_UP);
                  return new SecurityDetail(
                      isin,
                      resolvedPrice.storageKey(),
                      units,
                      price,
                      marketValue,
                      resolvedPrice.priceDate(),
                      resolvedPrice.priceSource());
                })
            .toList();
  }

  private BigDecimal calculateFeeBaseValue(NavComponentContext context) {
    BigDecimal securitiesValue = securitiesValueComponent.calculate(context);
    BigDecimal cashPosition = cashPositionComponent.calculate(context);
    BigDecimal receivables = receivablesComponent.calculate(context);
    BigDecimal payables = payablesComponent.calculate(context);
    BigDecimal pendingSubscriptions = subscriptionsComponent.calculate(context);
    BigDecimal blackrockAdjustment = blackrockAdjustmentComponent.calculate(context);
    BigDecimal pendingRedemptions = redemptionsComponent.calculate(context);
    return feeBaseValue(
        securitiesValue,
        cashPosition,
        receivables,
        pendingSubscriptions,
        blackrockAdjustment,
        payables,
        pendingRedemptions);
  }

  private BigDecimal feeBaseValue(
      BigDecimal securitiesValue,
      BigDecimal cashPosition,
      BigDecimal receivables,
      BigDecimal pendingSubscriptions,
      BigDecimal blackrockAdjustment,
      BigDecimal payables,
      BigDecimal pendingRedemptions) {
    BigDecimal assetValue =
        securitiesValue
            .add(cashPosition)
            .add(receivables)
            .add(pendingSubscriptions)
            .add(blackrockAdjustment);
    return assetValue.subtract(payables).subtract(pendingRedemptions);
  }

  public record FeeBaseValueResult(
      BigDecimal feeBaseValue,
      LocalDate positionReportDate,
      Map<String, ResolvedPrice> securityPrices) {}

  public Optional<FeeBaseValueResult> computeFeeBaseValue(
      TulevaFund fund, LocalDate calculationDate) {
    LocalDate positionReportDate = getPositionReportDate(fund, calculationDate);
    if (positionReportDate == null) {
      return Optional.empty();
    }

    Instant cutoff =
        publicHolidays
            .nextWorkingDay(positionReportDate)
            .atTime(fund.getNavCutoffTime())
            .atZone(ESTONIAN_ZONE)
            .toInstant();
    Instant priceCutoff = NavPriceMoment.USUAL_CUTOFF.priceCutoff(cutoff);
    NavComponentContext context =
        NavComponentContext.builder()
            .fund(fund)
            .calculationDate(calculationDate)
            .positionReportDate(positionReportDate)
            .priceDate(positionReportDate)
            .cutoff(cutoff)
            .priceCutoff(priceCutoff)
            .build();
    return Optional.of(
        new FeeBaseValueResult(
            calculateFeeBaseValue(context), positionReportDate, context.getSecurityPrices()));
  }

  @Transactional
  @Override
  public void backfillFees(TulevaFund fund, LocalDate from, LocalDate to) {
    for (LocalDate navDate = from; !navDate.isAfter(to); navDate = navDate.plusDays(1)) {
      var optional = computeFeeBaseValue(fund, navDate.plusDays(1));
      if (optional.isEmpty()) {
        continue;
      }
      log.info("Backfilling fees: fund={}, date={}", fund, navDate);
      var result = optional.get();
      navFees.calculateFeesForNav(fund, navDate, result.feeBaseValue(), result.securityPrices());
    }
    log.info("Fee backfill completed: fund={}, from={}, to={}", fund, from, to);
  }

  private void validateResult(NavCalculationResult result) {
    if (result.navPerUnit().signum() <= 0) {
      throw new IllegalStateException(
          "NAV per unit must be positive: navPerUnit=" + result.navPerUnit());
    }
  }
}
