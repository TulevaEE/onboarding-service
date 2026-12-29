package ee.tuleva.onboarding.comparisons.fundvalue.retrieval;

import static ee.tuleva.onboarding.comparisons.fundvalue.retrieval.DeutscheBoerseClient.XETRA_MARKET_IDENTIFIER_CODE;
import static ee.tuleva.onboarding.comparisons.fundvalue.retrieval.DeutscheBoerseClient.XETRA_TIMEZONE;
import static java.math.BigDecimal.ZERO;
import static java.time.DayOfWeek.SATURDAY;
import static java.time.DayOfWeek.SUNDAY;
import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.FundValueRepository;
import ee.tuleva.onboarding.comparisons.fundvalue.retrieval.DeutscheBoerseClient.DailyClose;
import ee.tuleva.onboarding.comparisons.fundvalue.retrieval.DeutscheBoerseClient.PriceInformation;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpServerErrorException.ServiceUnavailable;
import org.springframework.web.client.RestClient;

@Service
@Slf4j
@Profile("!staging")
@ToString(onlyExplicitlyIncluded = true)
public class DeutscheBoerseValueRetriever implements ComparisonIndexRetriever {

  @ToString.Include public static final String KEY = "DEUTSCHE_BOERSE_VALUE";
  public static final String PROVIDER = "DEUTSCHE_BOERSE";
  private static final LocalTime CLOSING_PRICE_FINALIZED_TIME = LocalTime.of(6, 0);

  private final DeutscheBoerseClient deutscheBoerse;
  private final Clock clock;
  private final InstrumentReferenceService instrumentReferenceService;
  private final FundValueRepository fundValueRepository;

  public DeutscheBoerseValueRetriever(
      RestClient.Builder restClientBuilder,
      Clock clock,
      InstrumentReferenceService instrumentReferenceService,
      FundValueRepository fundValueRepository,
      @Value("${deutsche-boerse.rate-limit-retry-delay:6s}") Duration rateLimitRetryDelay) {
    this.deutscheBoerse = new DeutscheBoerseClient(restClientBuilder.build(), rateLimitRetryDelay);
    this.clock = clock;
    this.instrumentReferenceService = instrumentReferenceService;
    this.fundValueRepository = fundValueRepository;
  }

  @Override
  public String getKey() {
    return KEY;
  }

  @Override
  public Set<String> expectedStorageKeys() {
    return instrumentReferenceService.getXetraIsins().stream()
        .map(DeutscheBoerseValueRetriever::storageKey)
        .collect(toSet());
  }

  @Override
  public List<FundValue> retrieveValuesForRange(LocalDate startDate, LocalDate endDate) {
    if (isWeekendAtXetra()) {
      log.info("Skipping Deutsche Boerse on a weekend: dayAtXetra={}", todayAtXetra());
      return List.of();
    }
    LocalDate cutoff = latestFinalizedDate();
    List<String> isins = isinsNotStoredThrough(latestWeekdayOnOrBefore(cutoff));
    List<FundValue> values = new ArrayList<>();
    for (int i = 0; i < isins.size(); i++) {
      String isin = isins.get(i);
      try {
        values.addAll(retrieveValuesForIsin(isin, startDate, endDate, cutoff));
      } catch (ServiceUnavailable e) {
        log.warn(
            "Deutsche Boerse rate limit persists, deferring to next run: deferredIsins={}",
            isins.subList(i, isins.size()));
        return values;
      } catch (RuntimeException e) {
        log.error("Failed to retrieve values for ISIN: {}", isin, e);
      }
    }
    return values;
  }

  private List<String> isinsNotStoredThrough(LocalDate tradingDay) {
    List<String> isins = instrumentReferenceService.getXetraIsins();
    Map<String, LocalDate> latestDates =
        fundValueRepository.findLatestDateByKeys(
            isins.stream().map(DeutscheBoerseValueRetriever::storageKey).collect(toSet()));
    return isins.stream()
        .filter(isin -> !isStoredThrough(latestDates.get(storageKey(isin)), tradingDay))
        .toList();
  }

  private static boolean isStoredThrough(@Nullable LocalDate latestDate, LocalDate tradingDay) {
    return latestDate != null && !latestDate.isBefore(tradingDay);
  }

  private static LocalDate latestWeekdayOnOrBefore(LocalDate date) {
    if (date.getDayOfWeek() == SUNDAY) {
      return date.minusDays(2);
    }
    if (date.getDayOfWeek() == SATURDAY) {
      return date.minusDays(1);
    }
    return date;
  }

  private static String storageKey(String isin) {
    return isin + "." + XETRA_MARKET_IDENTIFIER_CODE;
  }

  private List<FundValue> retrieveValuesForIsin(
      String isin, LocalDate startDate, LocalDate endDate, LocalDate cutoff) {
    LocalDate chartStartDate =
        Collections.max(List.of(startDate, firstDayChartFeedServes(endDate)));
    if (chartStartDate.isAfter(startDate)) {
      log.info(
          "Deutsche Boerse chart history reaches back nine years only: isin={}, requestedStartDate={}, chartStartDate={}",
          isin,
          startDate,
          chartStartDate);
    }
    List<DailyClose> bars = deutscheBoerse.dailyCloses(isin, chartStartDate, endDate);
    var storageKey = storageKey(isin);
    Optional<PriceInformation> priceInformation = deutscheBoerse.priceInformation(isin);
    Map<LocalDate, BigDecimal> fullPrecisionCloses =
        priceInformation
            .map(
                information ->
                    fullPrecisionCloses(
                        information,
                        previousWeekdayBar(bars, cutoff),
                        storageKey,
                        startDate,
                        endDate))
            .orElse(Map.of());

    var now = Instant.now(clock);
    List<FundValue> allValues =
        closesByDate(bars, fullPrecisionCloses).entrySet().stream()
            .map(
                close -> new FundValue(storageKey, close.getKey(), close.getValue(), PROVIDER, now))
            .toList();

    logLatestValue(storageKey, allValues);

    List<FundValue> nonZeroValues =
        allValues.stream().filter(fundValue -> fundValue.value().compareTo(ZERO) != 0).toList();

    int zeroFilteredCount = allValues.size() - nonZeroValues.size();
    if (zeroFilteredCount > 0) {
      log.warn("Filtered out {} zero-values for ISIN {} in date range", zeroFilteredCount, isin);
    }

    List<FundValue> finalizedValues =
        nonZeroValues.stream()
            .filter(fundValue -> !fundValue.date().isBefore(startDate))
            .filter(fundValue -> !fundValue.date().isAfter(cutoff))
            .toList();
    Optional<FundValue> latestFinalizedValue =
        finalizedValues.stream().max(comparing(FundValue::date));
    Optional<FundValue> heldBackValue =
        latestFinalizedValue.filter(value -> !fullPrecisionCloses.containsKey(value.date()));
    heldBackValue.ifPresent(
        value ->
            log.warn(
                "Holding back Deutsche Boerse close until it is known at full precision: isin={}, date={}, roundedClose={}",
                isin,
                value.date(),
                value.value()));

    return finalizedValues.stream()
        .filter(value -> heldBackValue.filter(value::equals).isEmpty())
        .toList();
  }

  private Optional<DailyClose> previousWeekdayBar(List<DailyClose> bars, LocalDate cutoff) {
    LocalDate previousWeekday = latestWeekdayOnOrBefore(todayAtXetra().minusDays(1));
    return bars.stream()
        .filter(bar -> !bar.date().isAfter(cutoff))
        .max(comparing(DailyClose::date))
        .filter(bar -> bar.date().equals(previousWeekday));
  }

  private Map<LocalDate, BigDecimal> fullPrecisionCloses(
      PriceInformation information,
      Optional<DailyClose> previousWeekdayBar,
      String storageKey,
      LocalDate startDate,
      LocalDate endDate) {
    return Stream.of(
            previousWeekdayBar.flatMap(
                bar -> previousTradingDayClose(information, bar, storageKey)),
            information.officialLastPrice(startDate, endDate))
        .flatMap(Optional::stream)
        .collect(
            toMap(
                DailyClose::date,
                DailyClose::value,
                (previousTradingDayClose, officialLastPrice) -> previousTradingDayClose));
  }

  private Optional<DailyClose> previousTradingDayClose(
      PriceInformation information, DailyClose previousWeekdayBar, String storageKey) {
    return Optional.ofNullable(information.closingPricePrevTradingDay())
        .filter(previousWeekdayBar::isRoundedFrom)
        .filter(
            close -> !isCloseStoredForAnEarlierDay(storageKey, previousWeekdayBar.date(), close))
        .map(close -> new DailyClose(previousWeekdayBar.date(), close));
  }

  private boolean isCloseStoredForAnEarlierDay(
      String storageKey, LocalDate date, BigDecimal close) {
    return fundValueRepository
        .findLastValueForFund(storageKey)
        .filter(stored -> stored.date().isBefore(date))
        .filter(stored -> stored.value().compareTo(close) == 0)
        .isPresent();
  }

  private static Map<LocalDate, BigDecimal> closesByDate(
      List<DailyClose> bars, Map<LocalDate, BigDecimal> fullPrecisionCloses) {
    Map<LocalDate, BigDecimal> closes =
        bars.stream()
            .collect(
                toMap(
                    DailyClose::date,
                    DailyClose::value,
                    (firstBar, repeatedBar) -> firstBar,
                    TreeMap::new));
    closes.putAll(fullPrecisionCloses);
    return closes;
  }

  private void logLatestValue(String identifier, List<FundValue> values) {
    if (values.isEmpty()) {
      log.info("Deutsche Boerse API response: ticker={}, no values returned", identifier);
      return;
    }
    var latest = values.stream().max(comparing(FundValue::date)).orElseThrow();
    log.info(
        "Deutsche Boerse API response: ticker={}, latestDate={}, value={}",
        identifier,
        latest.date(),
        latest.value());
  }

  private boolean isWeekendAtXetra() {
    LocalDate today = todayAtXetra();
    return !latestWeekdayOnOrBefore(today).equals(today);
  }

  private LocalDate todayAtXetra() {
    return ZonedDateTime.now(clock).withZoneSameInstant(XETRA_TIMEZONE).toLocalDate();
  }

  private LocalDate latestFinalizedDate() {
    var nowInExchangeTimezone = ZonedDateTime.now(clock).withZoneSameInstant(XETRA_TIMEZONE);
    if (nowInExchangeTimezone.toLocalTime().isBefore(CLOSING_PRICE_FINALIZED_TIME)) {
      return nowInExchangeTimezone.toLocalDate().minusDays(2);
    }
    return nowInExchangeTimezone.toLocalDate().minusDays(1);
  }

  private static LocalDate firstDayChartFeedServes(LocalDate endDate) {
    return endDate.minusYears(9);
  }
}
