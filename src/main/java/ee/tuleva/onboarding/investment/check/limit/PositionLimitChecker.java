package ee.tuleva.onboarding.investment.check.limit;

import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.HARD;
import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.OK;
import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.SOFT;
import static ee.tuleva.onboarding.investment.check.limit.LimitSeverity.positionSeverity;
import static ee.tuleva.onboarding.investment.check.limit.PositionBreach.LimitBasis.LEGAL_CAP_WITHOUT_A_LIMIT_ROW;
import static ee.tuleva.onboarding.investment.check.limit.PositionBreach.LimitBasis.LIMIT_ROW;

import ee.tuleva.onboarding.investment.check.limit.LimitSeverity.Reading;
import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
class PositionLimitChecker {

  private static final BigDecimal IFS_125_LG_1_PENSION_FUND_CAP_PER_FUND = new BigDecimal("30");
  private static final BigDecimal IFS_117_LG_1_CAP_PER_FUND = new BigDecimal("20");
  private static final BreachSeverity
      ABOVE_THE_LEGAL_CAP_WARNS_UNTIL_THE_CHECK_HAS_RUN_IN_PRODUCTION = SOFT;

  List<PositionBreach> check(
      TulevaFund fund,
      List<FundPosition> positions,
      BigDecimal grossAssetValue,
      List<PositionLimit> limits) {

    if (grossAssetValue.signum() == 0) {
      return List.of();
    }

    Map<String, PositionLimit> limitsByIsin =
        limits.stream().collect(Collectors.toMap(PositionLimit::getIsin, Function.identity()));

    return positions.stream()
        .filter(p -> p.getAccountId() != null)
        .map(
            p -> {
              String isin = Objects.requireNonNull(p.getAccountId());
              var marketValue =
                  Objects.requireNonNull(
                      p.getMarketValue(), "Position has no market value: isin=" + isin);
              var actualPercent = percentOf(marketValue, grossAssetValue);
              var limit = limitsByIsin.get(isin);
              return limit == null
                  ? checkedAgainstTheLegalCap(fund, p, isin, actualPercent)
                  : checkedAgainstItsRow(fund, isin, actualPercent, limit);
            })
        .toList();
  }

  private PositionBreach checkedAgainstItsRow(
      TulevaFund fund, String isin, BigDecimal actualPercent, PositionLimit limit) {
    var label =
        Objects.requireNonNull(
            limit.getLabel(), "Position limit missing label: isin=" + limit.getIsin());
    return new PositionBreach(
        fund,
        isin,
        label,
        actualPercent,
        limit.getSoftLimitPercent(),
        limit.getHardLimitPercent(),
        positionSeverity(
            new Reading(actualPercent, limit.getSoftLimitPercent(), limit.getHardLimitPercent())),
        LIMIT_ROW);
  }

  private PositionBreach checkedAgainstTheLegalCap(
      TulevaFund fund, FundPosition position, String isin, BigDecimal actualPercent) {
    var legalCap = legalCapPerFund(fund);
    return new PositionBreach(
        fund,
        isin,
        position.getAccountName(),
        actualPercent,
        legalCap,
        legalCap,
        legalCapSeverity(actualPercent, legalCap),
        LEGAL_CAP_WITHOUT_A_LIMIT_ROW);
  }

  private static BreachSeverity legalCapSeverity(BigDecimal actualPercent, BigDecimal legalCap) {
    return positionSeverity(new Reading(actualPercent, legalCap, legalCap)) == HARD
        ? ABOVE_THE_LEGAL_CAP_WARNS_UNTIL_THE_CHECK_HAS_RUN_IN_PRODUCTION
        : OK;
  }

  private static BigDecimal legalCapPerFund(TulevaFund fund) {
    return fund.isSavingsFund()
        ? IFS_117_LG_1_CAP_PER_FUND
        : IFS_125_LG_1_PENSION_FUND_CAP_PER_FUND;
  }

  private BigDecimal percentOf(BigDecimal value, BigDecimal total) {
    return value.multiply(BigDecimal.valueOf(100)).divide(total, 4, RoundingMode.HALF_UP);
  }
}
