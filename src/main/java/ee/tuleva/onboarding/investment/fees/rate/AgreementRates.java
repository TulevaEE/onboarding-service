package ee.tuleva.onboarding.investment.fees.rate;

import static ee.tuleva.onboarding.investment.fees.rate.RateBasis.AGREEMENT;
import static ee.tuleva.onboarding.investment.fees.rate.RateBasis.PUBLISHED_FALLBACK;
import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueProvider;
import ee.tuleva.onboarding.investment.fees.rate.AgreementOutcome.Computed;
import ee.tuleva.onboarding.investment.fees.rate.AgreementOutcome.Uncomputable;
import ee.tuleva.onboarding.investment.fees.rate.ProviderGate.Below;
import ee.tuleva.onboarding.investment.fees.rate.ProviderGate.NoProviderMinimum;
import ee.tuleva.onboarding.investment.fees.rate.ProviderGate.Reached;
import ee.tuleva.onboarding.investment.fees.rate.ProviderGate.Unmeasured;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@RequiredArgsConstructor
class AgreementRates {

  private static final String EUR_USD = "EURUSD.FOREX";
  private static final BigDecimal NO_REBATE = ZERO.setScale(8);
  private static final TypeReference<Map<String, Object>> TERMS = new TypeReference<>() {};

  private final MonthVolumeReader volumeReader;
  private final FundValueProvider fundValueProvider;
  private final RebateCalculator calculator;
  private final JsonMapper jsonMapper;
  private final ProviderMinimumGate providerMinimumGate;

  ComputedRate ofTheMonth(InstrumentFeeAgreement agreement, YearMonth period) {
    return compute(
        agreement,
        period,
        funds -> volumeReader.volumeOf(agreement.isin(), funds, period),
        period.atEndOfMonth());
  }

  ComputedRate soFar(InstrumentFeeAgreement agreement, LocalDate day) {
    return compute(
        agreement,
        YearMonth.from(day),
        funds -> volumeReader.volumeSoFar(agreement.isin(), funds, day),
        day);
  }

  private ComputedRate compute(
      InstrumentFeeAgreement agreement,
      YearMonth period,
      Function<List<TulevaFund>, Optional<MonthVolume>> volumeOf,
      LocalDate day) {
    return switch (providerMinimumGate.on(agreement, day)) {
      case NoProviderMinimum _ -> withTheAgreementsTerms(agreement, period, volumeOf, day);
      case Reached reached ->
          withTheAgreementsTerms(agreement, period, volumeOf, day)
              .measuredOnTheProvidersHoldings(volumeOf(reached.holdings()), reached.usdPerEur());
      case Below below ->
          rate(
              agreement,
              period,
              NO_REBATE,
              agreement.invoicedFeeRate(),
              AGREEMENT,
              null,
              volumeOf(below.holdings()),
              below.usdPerEur());
      case Unmeasured unmeasured ->
          publishedFallback(agreement, period, unmeasured.reason(), null, null);
    };
  }

  private ComputedRate withTheAgreementsTerms(
      InstrumentFeeAgreement agreement,
      YearMonth period,
      Function<List<TulevaFund>, Optional<MonthVolume>> volumeOf,
      LocalDate exchangeRateDateWithoutAVolume) {
    AgreementTerms terms;
    try {
      terms = AgreementTerms.of(jsonMapper.readValue(agreement.rebateTerms(), TERMS));
    } catch (JacksonException | IllegalArgumentException unreadableTerms) {
      return couldNotBeApplied(agreement, period, unreadableTerms, null, null);
    }
    if (!terms.needTheMonthsVolume(agreement.rebateKind()) || terms.volumeFunds().isEmpty()) {
      return applied(agreement, period, terms, null, exchangeRateDateWithoutAVolume);
    }
    return volumeOf
        .apply(terms.volumeFunds())
        .map(volume -> applied(agreement, period, terms, volume, exchangeRateDateWithoutAVolume))
        .orElseGet(
            () ->
                publishedFallback(
                    agreement,
                    period,
                    "the month's volume cannot be measured: a fund named in the agreement has"
                        + " no published NAV for the day, funds="
                        + terms.volumeFunds(),
                    null,
                    null));
  }

  private ComputedRate applied(
      InstrumentFeeAgreement agreement,
      YearMonth period,
      AgreementTerms terms,
      @Nullable MonthVolume volume,
      LocalDate exchangeRateDateWithoutAVolume) {
    var eurUsd =
        terms.needAnExchangeRate()
            ? eurUsdOn(rateDate(volume, exchangeRateDateWithoutAVolume))
            : null;
    AgreementOutcome outcome;
    try {
      outcome =
          calculator.apply(
              agreement.rebateKind(),
              terms.values(),
              new RebateInputs(
                  agreement.publishedOcf(), volume == null ? null : volume.amount(), eurUsd));
    } catch (IllegalArgumentException unapplicableTerms) {
      return couldNotBeApplied(agreement, period, unapplicableTerms, volume, eurUsd);
    }
    return switch (outcome) {
      case Computed computed ->
          rate(
              agreement,
              period,
              computed.rebateRate(),
              computed.invoicedFeeRate().add(agreement.invoicedFeeRate()),
              AGREEMENT,
              null,
              volume,
              eurUsd);
      case Uncomputable uncomputable ->
          publishedFallback(agreement, period, uncomputable.reason(), volume, eurUsd);
    };
  }

  private ComputedRate couldNotBeApplied(
      InstrumentFeeAgreement agreement,
      YearMonth period,
      RuntimeException unreadableOrUnapplicable,
      @Nullable MonthVolume volume,
      @Nullable BigDecimal eurUsd) {
    return publishedFallback(
        agreement,
        period,
        "the agreement could not be applied: "
            + unreadableOrUnapplicable.getClass().getSimpleName(),
        volume,
        eurUsd);
  }

  private ComputedRate publishedFallback(
      InstrumentFeeAgreement agreement,
      YearMonth period,
      String reason,
      @Nullable MonthVolume volume,
      @Nullable BigDecimal eurUsd) {
    log.warn(
        "Instrument rate falls back to the published OCF: isin={}, period={}, reason={}",
        agreement.isin(),
        period,
        reason);
    return rate(
        agreement,
        period,
        NO_REBATE,
        agreement.invoicedFeeRate(),
        PUBLISHED_FALLBACK,
        reason,
        volume,
        eurUsd);
  }

  private static ComputedRate rate(
      InstrumentFeeAgreement agreement,
      YearMonth period,
      BigDecimal rebateRate,
      BigDecimal invoicedFeeRate,
      RateBasis rateBasis,
      @Nullable String fallbackReason,
      @Nullable MonthVolume volume,
      @Nullable BigDecimal eurUsd) {
    return new ComputedRate(
        agreement.isin(),
        period,
        agreement.publishedOcf(),
        rebateRate,
        invoicedFeeRate,
        rateBasis,
        fallbackReason,
        agreement.rebateKind(),
        volume == null ? null : volume.amount(),
        volume == null ? null : volume.navDate(),
        eurUsd,
        agreement.id());
  }

  private static MonthVolume volumeOf(ValuedHoldings holdings) {
    return new MonthVolume(holdings.valueEur(), holdings.navDate());
  }

  private static LocalDate rateDate(
      @Nullable MonthVolume volume, LocalDate exchangeRateDateWithoutAVolume) {
    var navDate = volume == null ? null : volume.navDate();
    return navDate == null ? exchangeRateDateWithoutAVolume : navDate;
  }

  private @Nullable BigDecimal eurUsdOn(LocalDate date) {
    return fundValueProvider.getLatestValue(EUR_USD, date).map(FundValue::value).orElse(null);
  }
}
