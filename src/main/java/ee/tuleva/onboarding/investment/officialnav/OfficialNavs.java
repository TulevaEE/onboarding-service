package ee.tuleva.onboarding.investment.officialnav;

import ee.tuleva.onboarding.comparisons.fundvalue.EcbReferenceRates;
import ee.tuleva.onboarding.comparisons.fundvalue.LondonFixingRates;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OfficialNavs {

  private final OfficialNavRepository repository;
  private final LondonFixingRates londonFixingRates;
  private final EcbReferenceRates ecbReferenceRates;

  public Optional<OfficialNav> latestInEurOnOrBefore(
      String isin, LocalDate date, UsdPerEurRate usdPerEurRate) {
    return repository
        .findLatestOnOrBefore(isin, date)
        .flatMap(nav -> nav.inEur(usdPerEurOn(usdPerEurRate)));
  }

  public boolean hasPublishedOnOrAfter(String isin, LocalDate date) {
    return repository.findLatestNavDate(isin).filter(latest -> !latest.isBefore(date)).isPresent();
  }

  private Function<LocalDate, Optional<BigDecimal>> usdPerEurOn(UsdPerEurRate usdPerEurRate) {
    return switch (usdPerEurRate) {
      case LONDON_1600 -> londonFixingRates::usdPerEurOn;
      case ECB_REFERENCE -> ecbReferenceRates::usdPerEurOn;
    };
  }
}
