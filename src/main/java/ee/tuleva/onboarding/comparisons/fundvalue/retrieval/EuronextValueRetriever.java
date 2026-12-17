package ee.tuleva.onboarding.comparisons.fundvalue.retrieval;

import static java.math.BigDecimal.ZERO;
import static java.time.DayOfWeek.SATURDAY;
import static java.time.DayOfWeek.SUNDAY;
import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.FundValueRepository;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

@Service
@Slf4j
@ToString(onlyExplicitlyIncluded = true)
public class EuronextValueRetriever implements ComparisonIndexRetriever {

  @ToString.Include public static final String KEY = "EURONEXT_VALUE";
  public static final String PROVIDER = "EURONEXT";
  private static final String EURONEXT_PARIS_MARKET_IDENTIFIER_CODE = "XPAR";
  private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy");
  private static final ZoneId EURONEXT_TIMEZONE = ZoneId.of("Europe/Paris");
  private static final LocalTime CLOSING_PRICE_FINALIZED_TIME = LocalTime.of(6, 0);

  private final RestClient restClient;
  private final Clock clock;
  private final InstrumentReferenceService instrumentReferenceService;
  private final FundValueRepository fundValueRepository;
  private final RetryTemplate headerRowRetryTemplate;

  public EuronextValueRetriever(
      RestClient.Builder restClientBuilder,
      Clock clock,
      InstrumentReferenceService instrumentReferenceService,
      FundValueRepository fundValueRepository,
      @Value("${euronext.retry-delay:6s}") Duration retryDelay) {
    this.restClient = restClientBuilder.build();
    this.clock = clock;
    this.instrumentReferenceService = instrumentReferenceService;
    this.fundValueRepository = fundValueRepository;
    this.headerRowRetryTemplate = retryWhileHeaderRowIsMissing(retryDelay);
  }

  private static RetryTemplate retryWhileHeaderRowIsMissing(Duration delay) {
    return new RetryTemplate(
        RetryPolicy.builder()
            .includes(ResponseWithoutHeaderRow.class)
            .maxRetries(2)
            .delay(delay)
            .multiplier(2)
            .build());
  }

  @Override
  public String getKey() {
    return KEY;
  }

  @Override
  public Set<String> expectedStorageKeys() {
    return instrumentReferenceService.getEuronextParisIsins().stream()
        .map(EuronextValueRetriever::storageKey)
        .collect(toSet());
  }

  @Override
  public boolean requiresWorkingDay() {
    return true;
  }

  @Override
  public List<FundValue> retrieveValuesForRange(LocalDate startDate, LocalDate endDate) {
    LocalDate cutoff = latestFinalizedDate();
    return isinsNotStoredThrough(latestWeekdayOnOrBefore(cutoff)).stream()
        .flatMap(isin -> retrieveValuesForIsin(isin, startDate, endDate, cutoff).stream())
        .toList();
  }

  private List<String> isinsNotStoredThrough(LocalDate tradingDay) {
    List<String> isins = instrumentReferenceService.getEuronextParisIsins();
    Map<String, LocalDate> latestDates =
        fundValueRepository.findLatestDateByKeys(
            isins.stream().map(EuronextValueRetriever::storageKey).collect(toSet()));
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
    return isin + "." + EURONEXT_PARIS_MARKET_IDENTIFIER_CODE;
  }

  private List<FundValue> retrieveValuesForIsin(
      String isin, LocalDate startDate, LocalDate endDate, LocalDate cutoff) {
    var uri = buildUri(isin, startDate, endDate);
    var storageKey = storageKey(isin);

    Optional<EuronextCsv> csv;
    try {
      csv = headerRowRetryTemplate.invoke(() -> download(uri));
    } catch (ResponseWithoutHeaderRow e) {
      log.error(
          "Euronext CSV has no header row: storageKey={}, responseStart={}",
          storageKey,
          e.responseStart);
      return List.of();
    } catch (Exception e) {
      log.error("Failed to retrieve values for ISIN: {}", isin, e);
      return List.of();
    }

    if (csv.isEmpty()) {
      return List.of();
    }

    var now = clock.instant();
    List<FundValue> allValues = parseCsv(isin, csv.get(), storageKey, now);

    logLatestValue(storageKey, allValues);

    List<FundValue> nonZeroValues =
        allValues.stream().filter(fundValue -> fundValue.value().compareTo(ZERO) != 0).toList();

    int zeroFilteredCount = allValues.size() - nonZeroValues.size();
    if (zeroFilteredCount > 0) {
      log.warn("Filtered out {} zero-values for ISIN {} in date range", zeroFilteredCount, isin);
    }

    return nonZeroValues.stream().filter(fundValue -> !fundValue.date().isAfter(cutoff)).toList();
  }

  private String buildUri(String isin, LocalDate startDate, LocalDate endDate) {
    return UriComponentsBuilder.fromUriString(
            "https://live.euronext.com/en/ajax/AwlHistoricalPrice/getFullDownloadAjax/"
                + isin
                + "-"
                + EURONEXT_PARIS_MARKET_IDENTIFIER_CODE)
        .queryParam("format", "csv")
        .queryParam("decimal_separator", ".")
        .queryParam("date_form", "d/m/Y")
        .queryParam("adjusted", "Y")
        .queryParam("startdate", startDate)
        .queryParam("enddate", endDate)
        .build()
        .toUriString();
  }

  private Optional<EuronextCsv> download(String uri) {
    String body = restClient.get().uri(uri).retrieve().body(String.class);
    if (body == null || body.isBlank()) {
      return Optional.empty();
    }
    List<List<String>> lines = body.lines().map(EuronextValueRetriever::columns).toList();
    OptionalInt headerLine = headerLine(lines);
    if (headerLine.isEmpty()) {
      throw new ResponseWithoutHeaderRow(body);
    }
    return Optional.of(new EuronextCsv(lines, headerLine.getAsInt()));
  }

  private List<FundValue> parseCsv(String isin, EuronextCsv csv, String storageKey, Instant now) {
    List<String> preamble = csv.preamble();
    if (!preamble.contains(isin)) {
      log.error(
          "Euronext CSV is not for the requested instrument: storageKey={}, preamble={}",
          storageKey,
          preamble);
      return List.of();
    }

    List<String> header = csv.header();
    int closeColumn = header.indexOf("Close");
    if (closeColumn < 0) {
      log.error(
          "Euronext CSV has no official closing price column: storageKey={}, header={}",
          storageKey,
          header);
      return List.of();
    }

    return parseRows(csv.rows(), closeColumn, storageKey, now);
  }

  private OptionalInt headerLine(List<List<String>> lines) {
    return IntStream.range(0, lines.size())
        .filter(index -> lines.get(index).getFirst().equals("Date"))
        .findFirst();
  }

  private List<FundValue> parseRows(
      List<List<String>> rows, int closeColumn, String storageKey, Instant now) {
    try {
      return rows.stream()
          .filter(row -> row.size() > closeColumn && !row.get(closeColumn).isEmpty())
          .map(
              row ->
                  new FundValue(
                      storageKey,
                      LocalDate.parse(row.getFirst(), DATE_FORMATTER),
                      new BigDecimal(row.get(closeColumn)),
                      PROVIDER,
                      now))
          .toList();
    } catch (Exception e) {
      log.error("Failed to parse Euronext CSV rows: storageKey={}", storageKey, e);
      return List.of();
    }
  }

  private static List<String> columns(String line) {
    return Stream.of(line.split(";", -1)).map(column -> column.replace("\"", "").strip()).toList();
  }

  private void logLatestValue(String identifier, List<FundValue> values) {
    if (values.isEmpty()) {
      log.info("Euronext API response: ticker={}, no values returned", identifier);
      return;
    }
    var latest = values.stream().max(comparing(FundValue::date)).orElseThrow();
    log.info(
        "Euronext API response: ticker={}, latestDate={}, value={}",
        identifier,
        latest.date(),
        latest.value());
  }

  private record EuronextCsv(List<List<String>> lines, int headerIndex) {

    List<String> preamble() {
      return lines.subList(0, headerIndex).stream().map(List::getFirst).toList();
    }

    List<String> header() {
      return lines.get(headerIndex);
    }

    List<List<String>> rows() {
      return lines.subList(headerIndex + 1, lines.size());
    }
  }

  private static final class ResponseWithoutHeaderRow extends RuntimeException {

    private final String responseStart;

    ResponseWithoutHeaderRow(String body) {
      super("Euronext response has no header row");
      final int RESPONSE_START_LENGTH = 200;
      String flattened = body.strip().replaceAll("\\s+", " ");
      this.responseStart =
          flattened.substring(0, Math.min(flattened.length(), RESPONSE_START_LENGTH));
    }
  }

  private LocalDate latestFinalizedDate() {
    var nowInExchangeTimezone = ZonedDateTime.now(clock).withZoneSameInstant(EURONEXT_TIMEZONE);
    if (nowInExchangeTimezone.toLocalTime().isBefore(CLOSING_PRICE_FINALIZED_TIME)) {
      return nowInExchangeTimezone.toLocalDate().minusDays(2);
    }
    return nowInExchangeTimezone.toLocalDate().minusDays(1);
  }
}
