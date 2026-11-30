package ee.tuleva.onboarding.comparisons.fundvalue.retrieval;

import static java.math.BigDecimal.TWO;
import static java.math.RoundingMode.HALF_UP;
import static java.time.DayOfWeek.SATURDAY;
import static java.time.DayOfWeek.SUNDAY;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueProvider;
import ee.tuleva.onboarding.comparisons.fundvalue.LondonFixingRates;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

@Slf4j
@Service
@ToString(onlyExplicitlyIncluded = true)
public class EODHDLondonFixingRetriever implements ComparisonIndexRetriever {

  @ToString.Include private static final String STORAGE_KEY = LondonFixingRates.EUR_USD_KEY;
  private static final String PROVIDER = "EODHD";

  private static final String MINUTE_BARS_URL =
      "https://eodhd.com/api/intraday/EURUSD.FOREX"
          + "?api_token={token}&interval=1m&from={from}&to={to}&fmt=json";
  private static final ZoneId LONDON = ZoneId.of("Europe/London");
  private static final LocalTime LONDON_FIXING_TIME = LocalTime.of(16, 0);
  private static final Duration MINUTES_EITHER_SIDE_OF_THE_FIXING = Duration.ofMinutes(2);
  private static final int AVERAGED_MEDIAN_SCALE = 6;
  private static final int DAYS_ASKED_AGAIN_FOR_A_MISSING_FIXING = 7;

  private final RestClient restClient;
  private final Clock clock;
  private final String apiToken;
  private final LocalDate historyFrom;
  private final FundValueProvider fundValueProvider;

  public EODHDLondonFixingRetriever(
      RestClient.Builder restClientBuilder,
      Clock clock,
      FundValueProvider fundValueProvider,
      @Value("${eodhd.api-token:}") String apiToken,
      @Value("${official-nav.history-from}") String historyFrom) {
    this.restClient = restClientBuilder.build();
    this.clock = clock;
    this.apiToken = apiToken;
    this.historyFrom = LocalDate.parse(historyFrom);
    this.fundValueProvider = fundValueProvider;
  }

  @Override
  public String getKey() {
    return STORAGE_KEY;
  }

  @Override
  public List<FundValue> retrieveValuesForRange(LocalDate startDate, LocalDate endDate) {
    var lastClosedFixingDay = LocalDate.now(clock.withZone(LONDON)).minusDays(1);
    var lastDay = endDate.isBefore(lastClosedFixingDay) ? endDate : lastClosedFixingDay;
    var rates = new ArrayList<FundValue>();
    var lookBackStart = startDate.minusDays(DAYS_ASKED_AGAIN_FOR_A_MISSING_FIXING);
    for (var day = lookBackStart.isBefore(historyFrom) ? historyFrom : lookBackStart;
        !day.isAfter(lastDay);
        day = day.plusDays(1)) {
      if (day.getDayOfWeek() == SATURDAY || day.getDayOfWeek() == SUNDAY || isStored(day)) {
        continue;
      }
      try {
        fixingOn(day).ifPresent(rates::add);
      } catch (RestClientException e) {
        log.error(
            "EODHD London fixing request failed, the next run continues from here: date={},"
                + " reason={}",
            day,
            reasonWithoutTheTokenBearingRequestUrl(e));
        break;
      }
    }
    return rates;
  }

  private Optional<FundValue> fixingOn(LocalDate day) {
    var fixing = day.atTime(LONDON_FIXING_TIME).atZone(LONDON).toInstant();
    var from = fixing.minus(MINUTES_EITHER_SIDE_OF_THE_FIXING);
    var to = fixing.plus(MINUTES_EITHER_SIDE_OF_THE_FIXING);
    var bars =
        restClient
            .get()
            .uri(MINUTE_BARS_URL, apiToken, from.getEpochSecond(), to.getEpochSecond())
            .accept(APPLICATION_JSON)
            .retrieve()
            .body(JsonNode.class);
    if (bars == null) {
      return Optional.empty();
    }
    var closes =
        bars.valueStream()
            .filter(
                bar ->
                    bar.path("timestamp").longValueOpt().stream()
                        .mapToObj(Instant::ofEpochSecond)
                        .anyMatch(stamp -> isWithin(stamp, from, to)))
            .flatMap(bar -> bar.path("close").decimalValueOpt().stream())
            .filter(close -> close.signum() > 0)
            .sorted()
            .toList();
    return median(closes)
        .map(rate -> new FundValue(getKey(), day, rate, PROVIDER, clock.instant()));
  }

  private boolean isStored(LocalDate day) {
    return fundValueProvider.getValueForDate(getKey(), day).isPresent();
  }

  private static boolean isWithin(Instant moment, Instant from, Instant to) {
    return !moment.isBefore(from) && !moment.isAfter(to);
  }

  private static Optional<BigDecimal> median(List<BigDecimal> sortedCloses) {
    if (sortedCloses.isEmpty()) {
      return Optional.empty();
    }
    var middle = sortedCloses.size() / 2;
    if (sortedCloses.size() % 2 == 1) {
      return Optional.of(sortedCloses.get(middle));
    }
    return Optional.of(
        sortedCloses
            .get(middle - 1)
            .add(sortedCloses.get(middle))
            .divide(TWO, AVERAGED_MEDIAN_SCALE, HALF_UP));
  }

  private static String reasonWithoutTheTokenBearingRequestUrl(RestClientException e) {
    if (e instanceof RestClientResponseException responseException) {
      return "EODHD answered HTTP " + responseException.getStatusCode().value();
    }
    return "EODHD request failed (" + e.getClass().getSimpleName() + ")";
  }
}
