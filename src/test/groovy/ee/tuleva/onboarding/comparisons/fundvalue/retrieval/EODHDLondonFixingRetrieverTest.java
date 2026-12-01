package ee.tuleva.onboarding.comparisons.fundvalue.retrieval;

import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueProvider;
import ee.tuleva.onboarding.time.ClockConfig;
import ee.tuleva.onboarding.time.ClockHolder;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.test.autoconfigure.RestClientTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;

@RestClientTest(EODHDLondonFixingRetriever.class)
@Import(ClockConfig.class)
@TestPropertySource(
    properties = {"eodhd.api-token=test-token", "official-nav.history-from=2026-01-01"})
class EODHDLondonFixingRetrieverTest {

  @Autowired EODHDLondonFixingRetriever retriever;

  @Autowired MockRestServiceServer server;

  @MockitoBean FundValueProvider fundValueProvider;

  @AfterEach
  void cleanup() {
    server.reset();
    ClockHolder.setDefaultClock();
  }

  @Test
  void storesTheMedianOfTheMinuteClosesFromTwoMinutesBeforeToTwoMinutesAfterFourPmLondon() {
    var monday = Instant.parse("2026-11-09T10:00:00Z");
    ClockHolder.setClock(Clock.fixed(monday, UTC));
    storedExceptOn(LocalDate.of(2026, 11, 6));
    expectWindow(1793980680L, 1793980920L)
        .andRespond(
            withSuccess(
                minuteBars(
                    bar(1793980680L, "1.11457"),
                    bar(1793980740L, "1.11449"),
                    bar(1793980800L, "1.11477"),
                    bar(1793980860L, "1.11482"),
                    bar(1793980920L, "1.11459"),
                    bar(1793980980L, "1.11600")),
                APPLICATION_JSON));

    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2026, 11, 6), LocalDate.of(2026, 11, 9));

    assertThat(rates)
        .containsExactly(
            new FundValue(
                "EURUSD.LONDON_1600",
                LocalDate.of(2026, 11, 6),
                new BigDecimal("1.11459"),
                "EODHD",
                monday));
    server.verify();
  }

  @Test
  void readsFourPmLondonAsThreePmUtcInBritishSummerTime() {
    var thursday = Instant.parse("2026-07-02T10:00:00Z");
    ClockHolder.setClock(Clock.fixed(thursday, UTC));
    storedExceptOn(LocalDate.of(2026, 7, 1));
    expectWindow(1782917880L, 1782918120L)
        .andRespond(
            withSuccess(
                minuteBars(
                    bar(1782917880L, "1.17010"),
                    bar(1782918000L, "1.17030"),
                    bar(1782918120L, "1.17020")),
                APPLICATION_JSON));

    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 2));

    assertThat(rates)
        .extracting(FundValue::value)
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("1.17020"));
  }

  @Test
  void averagesTheMiddleTwoClosesToTheFiveDecimalsIndexValuesStoreWhenAMinuteHasNoBar() {
    ClockHolder.setClock(Clock.fixed(Instant.parse("2026-11-09T10:00:00Z"), UTC));
    storedExceptOn(LocalDate.of(2026, 11, 6));
    expectWindow(1793980680L, 1793980920L)
        .andRespond(
            withSuccess(
                minuteBars(
                    bar(1793980680L, "1.11457"),
                    bar(1793980740L, "1.11449"),
                    bar(1793980860L, "1.11482"),
                    bar(1793980920L, "1.11478")),
                APPLICATION_JSON));

    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2026, 11, 6), LocalDate.of(2026, 11, 9));

    assertThat(rates)
        .extracting(FundValue::value)
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("1.11468"));
  }

  @Test
  void backfillsNoFurtherThanTheHistoryStartAndSkipsWeekendsAndDaysWithoutTrading() {
    ClockHolder.setClock(Clock.fixed(Instant.parse("2026-01-06T10:00:00Z"), UTC));
    expectWindow(1767283080L, 1767283320L).andRespond(withSuccess("[]", APPLICATION_JSON));
    expectWindow(1767369480L, 1767369720L)
        .andRespond(withSuccess(minuteBars(bar(1767369600L, "1.17200")), APPLICATION_JSON));
    expectWindow(1767628680L, 1767628920L)
        .andRespond(withSuccess(minuteBars(bar(1767628800L, "1.17300")), APPLICATION_JSON));

    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2003, 1, 7), LocalDate.of(2026, 1, 6));

    assertThat(rates)
        .extracting(FundValue::date)
        .containsExactly(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 1, 5));
    server.verify();
  }

  @Test
  void stopsAtTheFirstFailedRequestAndKeepsTheRatesFetchedBeforeIt() {
    ClockHolder.setClock(Clock.fixed(Instant.parse("2026-01-06T10:00:00Z"), UTC));
    expectWindow(1767283080L, 1767283320L)
        .andRespond(withSuccess(minuteBars(bar(1767283200L, "1.17100")), APPLICATION_JSON));
    expectWindow(1767369480L, 1767369720L).andRespond(withServerError());

    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 6));

    assertThat(rates).extracting(FundValue::date).containsExactly(LocalDate.of(2026, 1, 1));
    server.verify();
  }

  @Test
  void asksAgainForAWeekdayOfTheLastWeekThatStillHasNoStoredRate() {
    ClockHolder.setClock(Clock.fixed(Instant.parse("2026-11-12T10:00:00Z"), UTC));
    storedExceptOn(LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 11));
    expectWindow(1793894280L, 1793894520L)
        .andRespond(withSuccess(minuteBars(bar(1793894400L, "1.11300")), APPLICATION_JSON));
    expectWindow(1794412680L, 1794412920L)
        .andRespond(withSuccess(minuteBars(bar(1794412800L, "1.11600")), APPLICATION_JSON));

    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2026, 11, 11), LocalDate.of(2026, 11, 12));

    assertThat(rates)
        .extracting(FundValue::date)
        .containsExactly(LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 11));
    server.verify();
  }

  @Test
  void leavesOutMinuteBarsWithoutAPositiveCloseOrATimestamp() {
    ClockHolder.setClock(Clock.fixed(Instant.parse("2026-11-09T10:00:00Z"), UTC));
    storedExceptOn(LocalDate.of(2026, 11, 6));
    expectWindow(1793980680L, 1793980920L)
        .andRespond(
            withSuccess(
                minuteBars(
                    bar(1793980680L, "0"),
                    bar(1793980740L, "-1.10000"),
                    "{\"timestamp\": 1793980800, \"close\": null}",
                    "{\"close\": 1.20000}",
                    bar(1793980860L, "1.11459")),
                APPLICATION_JSON));

    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2026, 11, 6), LocalDate.of(2026, 11, 9));

    assertThat(rates)
        .extracting(FundValue::value)
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("1.11459"));
  }

  @Test
  void storesTheRateUnderTheLondonFixingKey() {
    assertThat(retriever.getKey()).isEqualTo("EURUSD.LONDON_1600");
  }

  private org.springframework.test.web.client.ResponseActions expectWindow(long from, long to) {
    return server.expect(
        requestTo(
            "https://eodhd.com/api/intraday/EURUSD.FOREX?api_token=test-token&interval=1m"
                + "&from="
                + from
                + "&to="
                + to
                + "&fmt=json"));
  }

  private void storedExceptOn(LocalDate... missingDays) {
    var missing = List.of(missingDays);
    given(fundValueProvider.getValueForDate(eq("EURUSD.LONDON_1600"), any()))
        .willAnswer(
            invocation -> {
              LocalDate day = invocation.getArgument(1);
              return missing.contains(day)
                  ? Optional.empty()
                  : Optional.of(
                      new FundValue(
                          "EURUSD.LONDON_1600",
                          day,
                          new BigDecimal("1.10000"),
                          "EODHD",
                          Instant.parse("2026-11-01T00:00:00Z")));
            });
  }

  private static String minuteBars(String... bars) {
    return "[" + String.join(",", bars) + "]";
  }

  private static String bar(long timestamp, String close) {
    return """
        {"timestamp": %d, "gmtoffset": 0, "open": %s, "high": %s, "low": %s, "close": %s,
         "volume": 20000}
        """
        .formatted(timestamp, close, close, close, close);
  }
}
