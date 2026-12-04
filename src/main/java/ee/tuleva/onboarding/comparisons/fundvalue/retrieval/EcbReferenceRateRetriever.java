package ee.tuleva.onboarding.comparisons.fundvalue.retrieval;

import static java.util.function.Predicate.not;

import ee.tuleva.onboarding.comparisons.fundvalue.EcbReferenceRates;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import lombok.ToString;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
@ToString(onlyExplicitlyIncluded = true)
public class EcbReferenceRateRetriever implements ComparisonIndexRetriever {

  @ToString.Include private static final String STORAGE_KEY = EcbReferenceRates.EUR_USD_KEY;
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
    return STORAGE_KEY;
  }

  @Override
  public List<FundValue> retrieveValuesForRange(LocalDate startDate, LocalDate endDate) {
    var from = startDate.isBefore(historyFrom) ? historyFrom : startDate;
    if (from.isAfter(endDate)) {
      return List.of();
    }
    return Optional.ofNullable(
            restClient.get().uri(USD_PER_EURO_URL, from, endDate).retrieve().body(String.class))
        .map(this::ratesIn)
        .orElseGet(List::of);
  }

  private List<FundValue> ratesIn(String csv) {
    var lines = csv.lines().filter(not(String::isBlank)).toList();
    if (lines.isEmpty()) {
      return List.of();
    }
    var columns = Columns.of(lines.getFirst());
    var updatedAt = clock.instant();
    return lines.stream().skip(1).map(line -> rateOn(line, columns, updatedAt)).toList();
  }

  private FundValue rateOn(String line, Columns columns, Instant updatedAt) {
    return columns
        .datedRateIn(line.split(CSV_SEPARATOR, -1))
        .map(
            datedRate ->
                new FundValue(getKey(), datedRate.date(), datedRate.rate(), PROVIDER, updatedAt))
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "ECB reference rate answer has a row without a date and a positive rate,"
                        + " nothing of it is stored: line="
                        + line));
  }

  private record Columns(int date, int rate) {

    static Columns of(String headerLine) {
      var header = List.of(headerLine.trim().split(CSV_SEPARATOR));
      return new Columns(indexOf(header, DATE_COLUMN), indexOf(header, RATE_COLUMN));
    }

    Optional<DatedRate> datedRateIn(String[] cells) {
      if (cells.length <= Math.max(date, rate)) {
        return Optional.empty();
      }
      return dateOf(cells[date])
          .flatMap(day -> positiveRateOf(cells[rate]).map(value -> new DatedRate(day, value)));
    }

    private static Optional<LocalDate> dateOf(String cell) {
      try {
        return Optional.of(LocalDate.parse(cell.trim()));
      } catch (DateTimeParseException e) {
        return Optional.empty();
      }
    }

    private static Optional<BigDecimal> positiveRateOf(String cell) {
      try {
        return Optional.of(new BigDecimal(cell.trim())).filter(value -> value.signum() > 0);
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

  private record DatedRate(LocalDate date, BigDecimal rate) {}
}
