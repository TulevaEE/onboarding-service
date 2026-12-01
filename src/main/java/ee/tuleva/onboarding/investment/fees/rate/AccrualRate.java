package ee.tuleva.onboarding.investment.fees.rate;

import static ee.tuleva.onboarding.investment.fees.rate.RateBasis.PUBLISHED_FALLBACK;
import static ee.tuleva.onboarding.investment.fees.rate.RateStatus.PROVISIONAL;
import static ee.tuleva.onboarding.investment.fees.rate.RateStatus.RESOLVED;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

public record AccrualRate(
    long instrumentFeeId,
    String isin,
    long providerAgreementId,
    RateStatus status,
    @Nullable Long instrumentFeeRateId,
    BigDecimal rebateRate,
    BigDecimal invoicedFeeRate,
    RateBasis rateBasis) {

  public boolean fellBackToThePublishedOcf() {
    return rateBasis == PUBLISHED_FALLBACK;
  }

  static AccrualRate resolved(
      InstrumentFeeAgreement agreement, long providerAgreementId, ResolvedRate rate) {
    return new AccrualRate(
        agreement.id(),
        agreement.isin(),
        providerAgreementId,
        RESOLVED,
        rate.id(),
        rate.rebateRate(),
        rate.invoicedFeeRate(),
        rate.rateBasis());
  }

  static AccrualRate provisional(
      InstrumentFeeAgreement agreement, long providerAgreementId, ComputedRate rate) {
    return new AccrualRate(
        agreement.id(),
        agreement.isin(),
        providerAgreementId,
        PROVISIONAL,
        null,
        rate.rebateRate(),
        rate.invoicedFeeRate(),
        rate.rateBasis());
  }
}
