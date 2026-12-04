package ee.tuleva.onboarding.comparisons.fundvalue.retrieval;

import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.time.ClockConfig;
import ee.tuleva.onboarding.time.ClockHolder;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.test.autoconfigure.RestClientTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClientException;

@RestClientTest(EcbReferenceRateRetriever.class)
@Import(ClockConfig.class)
@TestPropertySource(properties = "official-nav.history-from=2026-01-01")
class EcbReferenceRateRetrieverTest {

  private static final Instant NOW = Instant.parse("2026-12-01T16:30:00Z");
  private static final MediaType CSV = MediaType.parseMediaType("text/csv");
  private static final String HEADER =
      "KEY,FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE\n";

  @Autowired EcbReferenceRateRetriever retriever;

  @Autowired MockRestServiceServer server;

  @BeforeEach
  void fixTheClock() {
    ClockHolder.setClock(Clock.fixed(NOW, UTC));
  }

  @AfterEach
  void cleanup() {
    server.reset();
    ClockHolder.setDefaultClock();
  }

  @Test
  void storesEachPublishedEcbReferenceRateAsUsdPerEuro() {
    expectRange("2026-11-27", "2026-12-01")
        .andRespond(
            withSuccess(
                HEADER
                    + row("2026-11-27", "1.0957")
                    + row("2026-11-30", "1.0894")
                    + row("2026-12-01", "1.0907"),
                CSV));

    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2026, 11, 27), LocalDate.of(2026, 12, 1));

    assertThat(rates)
        .containsExactly(
            rate(LocalDate.of(2026, 11, 27), "1.0957"),
            rate(LocalDate.of(2026, 11, 30), "1.0894"),
            rate(LocalDate.of(2026, 12, 1), "1.0907"));
    server.verify();
  }

  @Test
  void asksForNothingBeforeTheOfficialNavHistoryStart() {
    expectRange("2026-01-01", "2026-01-05")
        .andRespond(withSuccess(HEADER + row("2026-01-02", "1.1716"), CSV));

    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2003, 1, 7), LocalDate.of(2026, 1, 5));

    assertThat(rates).containsExactly(rate(LocalDate.of(2026, 1, 2), "1.1716"));
    server.verify();
  }

  @Test
  void asksNothingForARangeThatEndsBeforeTheOfficialNavHistoryStart() {
    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2025, 12, 1), LocalDate.of(2025, 12, 31));

    assertThat(rates).isEmpty();
    server.verify();
  }

  @Test
  void storesNothingForARangeTheEcbHasPublishedNoRateForYet() {
    expectRange("2026-11-28", "2026-11-29").andRespond(withSuccess("", CSV));

    var rates =
        retriever.retrieveValuesForRange(LocalDate.of(2026, 11, 28), LocalDate.of(2026, 11, 29));

    assertThat(rates).isEmpty();
    server.verify();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2026-11-27,NaN",
        "EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2026-11-27,0.0000",
        "EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2026-11-27,",
        "EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2026-11-27",
        "EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2026-11,1.0957",
        "EXR.D.USD.EUR.SP00.A"
      })
  void storesNothingOfAnAnswerWithAnUnusableRowSoTheNextRunAsksForTheSameDaysAgain(
      String unusableRow) {
    expectRange("2026-11-26", "2026-11-30")
        .andRespond(
            withSuccess(
                HEADER
                    + row("2026-11-26", "1.0984")
                    + unusableRow
                    + "\n"
                    + row("2026-11-30", "1.0894"),
                CSV));

    assertThatThrownBy(
            () ->
                retriever.retrieveValuesForRange(
                    LocalDate.of(2026, 11, 26), LocalDate.of(2026, 11, 30)))
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  @Test
  void failsTheRunWhenTheRequestFailsSoTheJobLogsAnErrorAndAsksAgainNextHour() {
    expectRange("2026-11-27", "2026-12-01").andRespond(withServerError());

    assertThatThrownBy(
            () ->
                retriever.retrieveValuesForRange(
                    LocalDate.of(2026, 11, 27), LocalDate.of(2026, 12, 1)))
        .isInstanceOf(RestClientException.class);
    server.verify();
  }

  @Test
  void failsWhenTheAnswerNamesNoDateOrRateColumn() {
    expectRange("2026-11-27", "2026-11-27")
        .andRespond(withSuccess("KEY,DATE,VALUE\nEXR.D.USD.EUR.SP00.A,2026-11-27,1.0957\n", CSV));

    assertThatThrownBy(
            () ->
                retriever.retrieveValuesForRange(
                    LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 27)))
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  private ResponseActions expectRange(String from, String to) {
    return server.expect(
        requestTo(
            "https://data-api.ecb.europa.eu/service/data/EXR/D.USD.EUR.SP00.A"
                + "?startPeriod="
                + from
                + "&endPeriod="
                + to
                + "&format=csvdata&detail=dataonly"));
  }

  private static String row(String date, String rate) {
    return "EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A," + date + "," + rate + "\n";
  }

  private static FundValue rate(LocalDate date, String usdPerEuro) {
    return new FundValue("EURUSD.ECB", date, new BigDecimal(usdPerEuro), "ECB", NOW);
  }
}
