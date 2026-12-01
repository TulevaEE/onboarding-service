package ee.tuleva.onboarding.investment.officialnav;

import ee.tuleva.onboarding.comparisons.fundvalue.LondonFixingRates;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OfficialNavs {

  private final OfficialNavRepository repository;
  private final LondonFixingRates londonFixingRates;

  public Optional<OfficialNav> latestInEurOnOrBefore(String isin, LocalDate date) {
    return repository
        .findLatestOnOrBefore(isin, date)
        .flatMap(nav -> nav.inEur(londonFixingRates::usdPerEurOn));
  }

  public boolean hasPublishedOnOrAfter(String isin, LocalDate date) {
    return repository.findLatestNavDate(isin).filter(latest -> !latest.isBefore(date)).isPresent();
  }
}
