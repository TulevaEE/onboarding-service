package ee.tuleva.onboarding.comparisons.fundvalue.retrieval;

import static java.math.RoundingMode.HALF_UP;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.web.client.HttpServerErrorException.ServiceUnavailable;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Reads the two unsigned Deutsche Börse endpoints, retrying while they rate limit. See {@code
 * fundvalue/CLAUDE.md} for what each one returns.
 */
@Slf4j
class DeutscheBoerseClient {

  static final String XETRA_MARKET_IDENTIFIER_CODE = "XETR";
  static final ZoneId XETRA_TIMEZONE = ZoneId.of("Europe/Berlin");
  private static final int COARSEST_CHART_DECIMALS = 2;

  private final RestClient restClient;
  private final RetryTemplate rateLimitRetryTemplate;

  DeutscheBoerseClient(RestClient restClient, Duration rateLimitRetryDelay) {
    this.restClient = restClient;
    this.rateLimitRetryTemplate = retryWhileRateLimited(rateLimitRetryDelay);
  }

  private static RetryTemplate retryWhileRateLimited(Duration delay) {
    return new RetryTemplate(
        RetryPolicy.builder()
            .includes(ServiceUnavailable.class)
            .maxRetries(3)
            .delay(delay)
            .multiplier(2)
            .maxDelay(delay.multipliedBy(4))
            .build());
  }

  List<DailyClose> dailyCloses(String isin, LocalDate startDate, LocalDate endDate) {
    ChartHistory history = get(chartHistoryUri(isin, startDate, endDate), ChartHistory.class);
    if (history == null) {
      throw new IllegalStateException("Chart history returned no body: isin=" + isin);
    }
    return history.dailyCloses();
  }

  Optional<PriceInformation> priceInformation(String isin) {
    var uri =
        UriComponentsBuilder.fromUriString(
                "https://api.live.deutsche-boerse.com/v1/data/price_information/single")
            .queryParam("isin", isin)
            .queryParam("mic", XETRA_MARKET_IDENTIFIER_CODE)
            .build()
            .toUriString();

    try {
      return Optional.ofNullable(get(uri, PriceInformation.class));
    } catch (ServiceUnavailable e) {
      throw e;
    } catch (Exception e) {
      log.warn("Failed to retrieve price information: isin={}", isin, e);
      return Optional.empty();
    }
  }

  private <T> @Nullable T get(String uri, Class<T> type) {
    return rateLimitRetryTemplate.invoke(
        () -> restClient.get().uri(uri).accept(APPLICATION_JSON).retrieve().body(type));
  }

  private static String chartHistoryUri(String isin, LocalDate startDate, LocalDate endDate) {
    return UriComponentsBuilder.fromUriString(
            "https://mobile-api.live.deutsche-boerse.com/v1/tradingview/history")
        .queryParam("symbol", XETRA_MARKET_IDENTIFIER_CODE + ":" + isin)
        .queryParam("resolution", "1D")
        .queryParam("from", startDate.atStartOfDay(XETRA_TIMEZONE).toEpochSecond())
        .queryParam("to", endDate.plusDays(1).atStartOfDay(XETRA_TIMEZONE).toEpochSecond() - 1)
        .build()
        .toUriString();
  }

  record ChartHistory(
      @JsonProperty("s") @Nullable String status,
      @JsonProperty("t") @Nullable List<Long> timestamps,
      @JsonProperty("c") @Nullable List<BigDecimal> closes) {

    List<DailyClose> dailyCloses() {
      if ("no_data".equals(status)) {
        return List.of();
      }
      if (!"ok".equals(status)
          || timestamps == null
          || closes == null
          || timestamps.size() != closes.size()) {
        throw new IllegalStateException(
            "Chart history is malformed: status=%s, timestamps=%s, closes=%s"
                .formatted(
                    status,
                    timestamps == null ? "absent" : timestamps.size(),
                    closes == null ? "absent" : closes.size()));
      }
      return IntStream.range(0, timestamps.size())
          .filter(i -> timestamps.get(i) != null && closes.get(i) != null)
          .mapToObj(
              i ->
                  new DailyClose(
                      Instant.ofEpochSecond(timestamps.get(i)).atZone(XETRA_TIMEZONE).toLocalDate(),
                      closes.get(i)))
          .toList();
    }
  }

  record DailyClose(LocalDate date, BigDecimal value) {

    boolean isRoundedFrom(BigDecimal fullPrecisionClose) {
      int decimals = Math.max(value.scale(), COARSEST_CHART_DECIMALS);
      return value.compareTo(fullPrecisionClose.setScale(decimals, HALF_UP)) == 0;
    }
  }

  record PriceInformation(
      @Nullable BigDecimal lastPrice,
      @Nullable OffsetDateTime timestampLastPrice,
      @Nullable String lastPriceIndicator,
      @Nullable BigDecimal closingPricePrevTradingDay) {

    Optional<DailyClose> officialLastPrice(LocalDate startDate, LocalDate endDate) {
      if (lastPrice == null || timestampLastPrice == null || lastPriceIndicator != null) {
        return Optional.empty();
      }
      LocalDate lastPriceDate = timestampLastPrice.atZoneSameInstant(XETRA_TIMEZONE).toLocalDate();
      if (lastPriceDate.isBefore(startDate) || lastPriceDate.isAfter(endDate)) {
        return Optional.empty();
      }
      return Optional.of(new DailyClose(lastPriceDate, lastPrice));
    }
  }
}
