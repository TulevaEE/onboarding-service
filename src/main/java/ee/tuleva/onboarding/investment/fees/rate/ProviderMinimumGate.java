package ee.tuleva.onboarding.investment.fees.rate;

import static ee.tuleva.onboarding.investment.fees.rate.RebateKind.NONE;
import static java.math.RoundingMode.HALF_UP;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.comparisons.fundvalue.EcbReferenceRates;
import ee.tuleva.onboarding.investment.fees.rate.ProviderGate.Below;
import ee.tuleva.onboarding.investment.fees.rate.ProviderGate.NoProviderMinimum;
import ee.tuleva.onboarding.investment.fees.rate.ProviderGate.Reached;
import ee.tuleva.onboarding.investment.fees.rate.ProviderGate.Unmeasured;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ProviderMinimumGate {

  private static final int THE_MINIMUM_IS_HELD_IN_WHOLE_CENTS = 2;

  private final ProviderMinimumRepository minimums;
  private final InstrumentFeeAgreementRepository agreements;
  private final SettledHoldings settledHoldings;
  private final EcbReferenceRates ecbReferenceRates;

  ProviderGate on(InstrumentFeeAgreement agreement, LocalDate day) {
    var providerAgreementId = agreement.providerAgreementId();
    if (providerAgreementId == null || agreement.rebateKind() == NONE) {
      return new NoProviderMinimum();
    }
    return minimums
        .inForceOn(providerAgreementId, day)
        .map(minimum -> measured(minimum, providerAgreementId, day))
        .orElseGet(NoProviderMinimum::new);
  }

  private ProviderGate measured(ProviderMinimum minimum, long providerAgreementId, LocalDate day) {
    return settledHoldings
        .valuedOn(isinsUnder(providerAgreementId, day), day)
        .map(holdings -> against(minimum, holdings))
        .orElseGet(
            () ->
                new Unmeasured(
                    "the provider's holdings cannot be valued at their official NAVs for its"
                        + " minimum: day="
                        + day));
  }

  private ProviderGate against(ProviderMinimum minimum, ValuedHoldings holdings) {
    if (holdings.valueEur().signum() == 0) {
      return new Below(holdings, null);
    }
    if (!minimum.inUsd()) {
      return compared(holdings, holdings.valueEur(), minimum, null);
    }
    var navDate = holdings.navDate();
    return Optional.ofNullable(navDate)
        .flatMap(ecbReferenceRates::usdPerEurOn)
        .map(
            usdPerEur ->
                compared(holdings, holdings.valueEur().multiply(usdPerEur), minimum, usdPerEur))
        .orElseGet(
            () ->
                new Unmeasured(
                    "the provider's USD minimum has no ECB rate on its holdings' NAV date:"
                        + " navDate="
                        + navDate));
  }

  private static ProviderGate compared(
      ValuedHoldings holdings,
      BigDecimal valueInTheMinimumsCurrency,
      ProviderMinimum minimum,
      @Nullable BigDecimal usdPerEur) {
    return valueInTheMinimumsCurrency
                .setScale(THE_MINIMUM_IS_HELD_IN_WHOLE_CENTS, HALF_UP)
                .compareTo(minimum.amount())
            < 0
        ? new Below(holdings, usdPerEur)
        : new Reached(holdings, usdPerEur);
  }

  private Set<String> isinsUnder(long providerAgreementId, LocalDate day) {
    return agreements.findAllValidOn(day).stream()
        .filter(agreement -> Objects.equals(agreement.providerAgreementId(), providerAgreementId))
        .map(InstrumentFeeAgreement::isin)
        .collect(toSet());
  }
}
