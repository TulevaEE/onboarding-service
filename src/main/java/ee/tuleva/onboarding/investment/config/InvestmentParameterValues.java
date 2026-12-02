package ee.tuleva.onboarding.investment.config;

import static ee.tuleva.onboarding.investment.config.InvestmentParameter.FUND_VALUE_INTEGRITY_CROSS_PROVIDER_TOLERANCE_PERCENT;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.FUND_VALUE_INTEGRITY_DEUTSCHE_BOERSE_ROUNDING_ALLOWANCE;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.FUND_VALUE_INTEGRITY_MAX_SOURCE_LAG_WORKING_DAYS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.FUND_VALUE_INTEGRITY_ROUNDED_PRICE_TOLERANCE_PERCENT;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.ISSUE_REDEMPTION_PRICE_DEVIATION_THRESHOLD;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.NAV_IMPACT_VOLUME_THRESHOLD;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.REDEMPTION_LIQUIDITY_WARNING_SHARE_OF_AUM;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.REDEMPTION_PAYOUT_WARNING_THRESHOLD;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValueIntegrityThresholds;
import ee.tuleva.onboarding.savings.IssueRedemptionPriceThreshold;
import ee.tuleva.onboarding.savings.RedemptionAlertThresholds;
import ee.tuleva.onboarding.savings.fund.nav.NavImpactThreshold;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class InvestmentParameterValues
    implements NavImpactThreshold,
        RedemptionAlertThresholds,
        IssueRedemptionPriceThreshold,
        FundValueIntegrityThresholds {

  private final InvestmentParameterRepository repository;

  @Override
  public BigDecimal navImpactVolumeThreshold(LocalDate asOf) {
    return repository.findLatestValue(NAV_IMPACT_VOLUME_THRESHOLD, asOf);
  }

  @Override
  public Optional<BigDecimal> redemptionPayoutWarningThreshold(TulevaFund fund, LocalDate asOf) {
    return repository.findLatestValueIfPresent(REDEMPTION_PAYOUT_WARNING_THRESHOLD, fund, asOf);
  }

  @Override
  public Optional<BigDecimal> redemptionLiquidityWarningShareOfAum(
      TulevaFund fund, LocalDate asOf) {
    return repository.findLatestValueIfPresent(
        REDEMPTION_LIQUIDITY_WARNING_SHARE_OF_AUM, fund, asOf);
  }

  @Override
  public BigDecimal issueRedemptionPriceDeviationThreshold(TulevaFund fund, LocalDate asOf) {
    return repository.findLatestValue(ISSUE_REDEMPTION_PRICE_DEVIATION_THRESHOLD, fund, asOf);
  }

  @Override
  public int maxSourceLagWorkingDays(LocalDate asOf) {
    return repository
        .findLatestValue(FUND_VALUE_INTEGRITY_MAX_SOURCE_LAG_WORKING_DAYS, asOf)
        .intValueExact();
  }

  @Override
  public BigDecimal crossProviderTolerancePercent(LocalDate asOf) {
    return repository.findLatestValue(FUND_VALUE_INTEGRITY_CROSS_PROVIDER_TOLERANCE_PERCENT, asOf);
  }

  @Override
  public BigDecimal roundedPriceTolerancePercent(LocalDate asOf) {
    return repository.findLatestValue(FUND_VALUE_INTEGRITY_ROUNDED_PRICE_TOLERANCE_PERCENT, asOf);
  }

  @Override
  public BigDecimal deutscheBoerseRoundingAllowance(LocalDate asOf) {
    return repository.findLatestValue(
        FUND_VALUE_INTEGRITY_DEUTSCHE_BOERSE_ROUNDING_ALLOWANCE, asOf);
  }
}
