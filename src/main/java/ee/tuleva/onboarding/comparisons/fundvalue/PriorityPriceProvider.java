package ee.tuleva.onboarding.comparisons.fundvalue;

import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.*;
import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.BLACKROCK;
import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PriorityPriceProvider {

  public static final int MAX_LOOKBACK_DAYS = 14;

  public record PriceFeed(
      PriceSource source, Function<InstrumentReference, Optional<String>> storageKey) {

    boolean published(FundValue fundValue) {
      return source.name().equals(fundValue.provider());
    }
  }

  private static final List<PriceFeed> PRICE_FEEDS =
      List.of(
          new PriceFeed(BLACKROCK, InstrumentReference::getBlackrockStorageKey),
          new PriceFeed(MORNINGSTAR, InstrumentReference::getMorningstarStorageKey),
          new PriceFeed(EURONEXT, InstrumentReference::getEuronextParisStorageKey),
          new PriceFeed(EODHD, InstrumentReference::getEodhdStorageKey),
          new PriceFeed(DEUTSCHE_BOERSE, InstrumentReference::getXetraStorageKey),
          new PriceFeed(YAHOO, instrument -> Optional.ofNullable(instrument.getYahooTicker())));

  public static List<PriceFeed> priceFeeds() {
    return PRICE_FEEDS;
  }

  private final FundValueProvider fundValueProvider;
  private final InstrumentReferenceService instrumentReferenceService;

  public Optional<FundValue> resolve(String isin, LocalDate date) {
    return resolve(isin, date, null);
  }

  public Optional<FundValue> resolve(String isin, LocalDate date, @Nullable Instant updatedBefore) {
    return instrumentReferenceService
        .findByIsin(isin)
        .flatMap(
            instrument ->
                resolveForInstrument(
                    instrument, date, updatedBefore, date.minusDays(MAX_LOOKBACK_DAYS)));
  }

  public Optional<FundValue> resolveAnyAge(String isin, LocalDate date) {
    return instrumentReferenceService
        .findByIsin(isin)
        .flatMap(
            instrument ->
                latest(
                    candidates(
                        instrument,
                        storageKey -> fundValueProvider.getLatestValue(storageKey, date))));
  }

  private Optional<FundValue> resolveForInstrument(
      InstrumentReference instrument,
      LocalDate date,
      @Nullable Instant updatedBefore,
      LocalDate earliestAllowed) {
    return latest(
        candidates(instrument, storageKey -> fetchLatestValue(storageKey, date, updatedBefore))
            .filter(fundValue -> !fundValue.date().isBefore(earliestAllowed)));
  }

  private Stream<FundValue> candidates(
      InstrumentReference instrument, Function<String, Optional<FundValue>> latestValue) {
    return PRICE_FEEDS.stream()
        .flatMap(
            feed ->
                feed
                    .storageKey()
                    .apply(instrument)
                    .flatMap(latestValue)
                    .filter(feed::published)
                    .stream())
        .filter(fundValue -> fundValue.value().compareTo(ZERO) != 0)
        .filter(fundValue -> !isEodhdLastTradeOfAParisListing(instrument, fundValue));
  }

  private Optional<FundValue> latest(Stream<FundValue> candidates) {
    return candidates.max(
        Comparator.comparing(FundValue::date)
            .thenComparing(fundValue -> providerPriority(fundValue.provider())));
  }

  private static boolean isEodhdLastTradeOfAParisListing(
      InstrumentReference instrument, FundValue fundValue) {
    return instrument.getEuronextParisStorageKey().isPresent()
        && instrument.getEodhdStorageKey().filter(fundValue.key()::equals).isPresent();
  }

  private Optional<FundValue> fetchLatestValue(
      String storageKey, LocalDate date, @Nullable Instant updatedBefore) {
    if (updatedBefore != null) {
      return fundValueProvider.getLatestValue(storageKey, date, updatedBefore);
    }
    return fundValueProvider.getLatestValue(storageKey, date);
  }

  private int providerPriority(String provider) {
    List<String> providerNames = PRICE_FEEDS.stream().map(feed -> feed.source().name()).toList();
    int index = providerNames.indexOf(provider);
    return index >= 0 ? providerNames.size() - index : -1;
  }
}
