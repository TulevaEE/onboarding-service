package ee.tuleva.onboarding.comparisons.fundvalue.retrieval;

import static java.util.function.Predicate.not;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Slf4j
@Service
@ToString(onlyExplicitlyIncluded = true)
public class EcbReferenceRateRetriever implements ComparisonIndexRetriever {

  @ToString.Include public static final String KEY = "EURUSD.ECB";
  private static final String PROVIDER = "ECB";

  private static final String USD_PER_EURO_URL =
      "https://data-api.ecb.europa.eu/service/data/EXR/D.USD.EUR.SP00.A"
          + "?startPeriod={from}&endPeriod={to}&format=csvdata&detail=dataonly";
  private static final String DATE_COLUMN = "TIME_PERIOD";
  private static final String RATE_COLUMN = "OBS_VALUE";
  private static final String CSV_SEPARATOR = ",";

  private final RestClient restClient;
  private final Clock clock;
  private final LocalDate historyFrom;

  public EcbReferenceRateRetriever(
      RestClient.Builder restClientBuilder,
      Clock clock,
      @Value("${official-nav.history-from}") String historyFrom) {
    this.restClient = restClientBuilder.build();
    this.clock = clock;
    this.historyFrom = LocalDate.parse(historyFrom);
  }

  @Override
  public String getKey() {
    return KEY;
  }

  @Override
  public List<FundValue> retrieveValuesForRange(LocalDate startDate, LocalDate endDate) {
    var from = startDate.isBefore(historyFrom) ? historyFrom : startDate;
    if (from.isAfter(endDate)) {
      return List.of();
    }
    return answerFor(from, endDate).map(this::ratesIn).orElseGet(List::of);
  }

  private Optional<String> answerFor(LocalDate from, LocalDate to) {
    try {
      return Optional.ofNullable(
          restClient.get().uri(USD_PER_EURO_URL, from, to).retrieve().body(String.class));
    } catch (RestClientException e) {
      throw new ComparisonIndexUnavailableException(
          "ECB reference rate request failed: from="
              + from
              + ", to="
              + to
              + ", reason="
              + e.getClass().getSimpleName());
    }
  }

  private List<FundValue> ratesIn(String csv) {
    var lines = csv.lines().filter(not(String::isBlank)).toList();
    if (lines.isEmpty()) {
      return List.of();
    }
    var columns = Columns.of(lines.getFirst());
    var updatedAt = clock.instant();
    return lines.stream()
        .skip(1)
        .flatMap(line -> rateOn(line, columns, updatedAt).stream())
        .toList();
  }

  private Optional<FundValue> rateOn(String line, Columns columns, Instant updatedAt) {
    var cells = line.split(CSV_SEPARATOR, -1);
    var rate = columns.rateIn(cells);
    if (rate.isEmpty()) {
      log.warn("ECB reference rate row without a positive rate left out: line={}", line);
      return Optional.empty();
    }
    return Optional.of(
        new FundValue(getKey(), columns.dateIn(cells), rate.get(), PROVIDER, updatedAt));
  }

  private record Columns(int date, int rate) {

    static Columns of(String headerLine) {
      var header = List.of(headerLine.trim().split(CSV_SEPARATOR));
      return new Columns(indexOf(header, DATE_COLUMN), indexOf(header, RATE_COLUMN));
    }

    LocalDate dateIn(String[] cells) {
      return LocalDate.parse(cells[date].trim());
    }

    Optional<BigDecimal> rateIn(String[] cells) {
      if (cells.length <= Math.max(date, rate)) {
        return Optional.empty();
      }
      try {
        return Optional.of(new BigDecimal(cells[rate].trim())).filter(value -> value.signum() > 0);
      } catch (NumberFormatException e) {
        return Optional.empty();
      }
    }

    private static int indexOf(List<String> header, String column) {
      var index = header.indexOf(column);
      if (index < 0) {
        throw new IllegalStateException(
            "ECB reference rate answer has no expected column: column="
                + column
                + ", header="
                + header);
      }
      return index;
    }
  }
}
