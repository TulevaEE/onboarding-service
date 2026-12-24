package ee.tuleva.onboarding.investment.fees.rate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import org.jspecify.annotations.Nullable;

record ComputedRate(
    String isin,
    YearMonth period,
    BigDecimal publishedOcf,
    BigDecimal rebateRate,
    BigDecimal invoicedFeeRate,
    RateBasis rateBasis,
    @Nullable String fallbackReason,
    RebateKind rebateKind,
    @Nullable BigDecimal volumeEur,
    @Nullable LocalDate volumeNavDate,
    @Nullable BigDecimal eurUsd,
    long instrumentFeeId) {

  BigDecimal netOcf() {
    return publishedOcf.subtract(rebateRate).add(invoicedFeeRate);
  }

  ComputedRate measuredOnTheProvidersHoldings(
      MonthVolume providersVolume, @Nullable BigDecimal providersUsdPerEur) {
    if (volumeEur != null) {
      return this;
    }
    return new ComputedRate(
        isin,
        period,
        publishedOcf,
        rebateRate,
        invoicedFeeRate,
        rateBasis,
        fallbackReason,
        rebateKind,
        providersVolume.amount(),
        providersVolume.navDate(),
        eurUsd == null ? providersUsdPerEur : eurUsd,
        instrumentFeeId);
  }
}
