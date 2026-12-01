package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.VANGUARD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.test.autoconfigure.RestClientTest;
import org.springframework.test.web.client.MockRestServiceServer;

@RestClientTest(VanguardNavClient.class)
class VanguardNavClientTest {

  private static final String NORTH_AMERICA_QUERY =
      "query { funds(portIds: [\"E040\"]) { pricingDetails { navPrices(startDate: \"2026-11-20\","
          + " endDate: \"2026-11-27\", limit: 0) { items { price asOfDate currencyCode } } } } }";

  @Autowired VanguardNavClient client;

  @Autowired MockRestServiceServer server;

  @Test
  void asksForTheNavPricesOfTheFundIdBetweenTheRequestedDays() {
    expectQuery()
        .andRespond(
            withSuccess(
                navPrices(
                    """
                    {"price": 8.6963, "asOfDate": "2026-11-27", "currencyCode": "USD"},
                    {"price": 8.5576, "asOfDate": "2026-11-26", "currencyCode": "USD"}
                    """),
                APPLICATION_JSON));

    var navs =
        client.publishedNavs(
            feed("E040", "USD"), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27));

    assertThat(navs)
        .isEqualTo(
            new TreeMap<>(
                Map.of(
                    LocalDate.of(2026, 11, 26), new BigDecimal("8.5576"),
                    LocalDate.of(2026, 11, 27), new BigDecimal("8.6963"))));
  }

  @Test
  void refusesAPriceInAnotherCurrencyThanTheInstrumentIsConfiguredFor() {
    expectQuery()
        .andRespond(
            withSuccess(
                navPrices(
                    """
                    {"price": 8.6963, "asOfDate": "2026-11-27", "currencyCode": "USD"}
                    """),
                APPLICATION_JSON));

    assertThatThrownBy(
            () ->
                client.publishedNavs(
                    feed("E040", "EUR"), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aGraphqlErrorIsAnErrorNotAnEmptyHistory() {
    expectQuery()
        .andRespond(
            withSuccess(
                """
                {"errors": [{"message": "Unknown port id"}], "data": null}
                """,
                APPLICATION_JSON));

    assertThatThrownBy(
            () ->
                client.publishedNavs(
                    feed("E040", "USD"), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void cannotAskWithoutTheVanguardFundId() {
    assertThatThrownBy(
            () ->
                client.publishedNavs(
                    feed(null, "USD"), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void isTheVanguardSource() {
    assertThat(client.source()).isEqualTo(VANGUARD);
  }

  private org.springframework.test.web.client.ResponseActions expectQuery() {
    return server
        .expect(requestTo("https://www.vanguard.co.uk/gpx/graphql"))
        .andExpect(method(POST))
        .andExpect(header("x-consumer-id", "uk0"))
        .andExpect(
            content()
                .json("{\"query\": \"%s\"}".formatted(NORTH_AMERICA_QUERY.replace("\"", "\\\""))));
  }

  private static OfficialNavFeed feed(String fundId, String currency) {
    return new OfficialNavFeed("IE000O58J820", VANGUARD, fundId, currency);
  }

  private static String navPrices(String items) {
    return """
        {"data": {"funds": [{"pricingDetails": {"navPrices": {"items": [%s]}}}]}}
        """
        .formatted(items);
  }
}
