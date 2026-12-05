package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.investment.fees.instrument.DayHoldings.INPUTS_AT_MOST_DAYS_BEFORE_THE_DAY;
import static ee.tuleva.onboarding.investment.fees.instrument.InstrumentPrice.OFFICIAL_NAV;

import ee.tuleva.onboarding.comparisons.fundvalue.PriorityPriceProvider;
import ee.tuleva.onboarding.comparisons.fundvalue.SourcedPrice;
import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.investment.officialnav.OfficialNavs;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class DayPriceReader {

  private final PriorityPriceProvider priorityPriceProvider;
  private final InstrumentReferenceService instrumentReferenceService;
  private final OfficialNavs officialNavs;

  Optional<InstrumentPrice> priceOn(String isin, LocalDate day, Holding holding) {
    var navPrice =
        holding.priceInTheNavReport().filter(price -> isRecentEnough(price.priceDate(), day));
    return exchangeTraded(isin)
        ? navPrice
            .map(price -> officialNavOnTheDateOf(isin, price, day))
            .or(() -> officialNavOn(isin, day, day))
            .or(() -> ownPriceOn(isin, day))
        : ownPriceOn(isin, day).or(() -> navPrice);
  }

  private InstrumentPrice officialNavOnTheDateOf(
      String isin, InstrumentPrice navPrice, LocalDate day) {
    return officialNavs.hasPublishedOnOrAfter(isin, navPrice.priceDate())
        ? officialNavOn(isin, navPrice.priceDate(), day).orElse(navPrice)
        : navPrice;
  }

  private boolean exchangeTraded(String isin) {
    return instrumentReferenceService
        .findByIsin(isin)
        .map(InstrumentReference::isExchangeTraded)
        .orElse(false);
  }

  private Optional<InstrumentPrice> officialNavOn(
      String isin, LocalDate onOrBefore, LocalDate day) {
    return officialNavs
        .latestInEurOnOrBefore(isin, onOrBefore)
        .filter(nav -> isRecentEnough(nav.navDate(), day))
        .map(nav -> new InstrumentPrice(nav.nav(), nav.navDate(), OFFICIAL_NAV));
  }

  private Optional<InstrumentPrice> ownPriceOn(String isin, LocalDate day) {
    return priorityPriceProvider
        .resolve(isin, day)
        .map(SourcedPrice::fundValue)
        .filter(value -> isRecentEnough(value.date(), day))
        .map(value -> new InstrumentPrice(value.value(), value.date(), value.provider()));
  }

  private static boolean isRecentEnough(LocalDate priceDate, LocalDate day) {
    return !priceDate.isBefore(day.minusDays(INPUTS_AT_MOST_DAYS_BEFORE_THE_DAY));
  }
}
