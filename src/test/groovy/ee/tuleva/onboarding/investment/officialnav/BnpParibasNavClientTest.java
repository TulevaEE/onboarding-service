package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.BNP_PARIBAS;
import static ee.tuleva.onboarding.instrument.OfficialNavSource.INVESCO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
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

@RestClientTest(BnpParibasNavClient.class)
class BnpParibasNavClientTest {

  private static final OfficialNavFeed EUROPE_MIN_TE =
      new OfficialNavFeed("LU1291099718", BNP_PARIBAS, null, "EUR");

  @Autowired BnpParibasNavClient client;

  @Autowired MockRestServiceServer server;

  @Test
  void readsEveryDailyNavTheIssuerPublishesForTheIsinInTheFeedCurrency() {
    server
        .expect(
            requestTo(
                "https://api.bnpparibas-am.com/push-raw/navs/fast"
                    + "?currency=EUR&product_gids=LU1291099718&granularity=day"))
        .andRespond(
            withSuccess(
                """
                {"LU1291099718": [
                  {"date": "2026-11-26", "value": 20.6662, "type": "PRICE_NAV"},
                  {"date": "2026-11-25", "value": 20.5126, "type": "PRICE_NAV"},
                  {"date": "2026-11-24", "value": 20.4, "type": "PRICE_OTHER"},
                  {"date": "2026-11-23", "value": null, "type": "PRICE_NAV"},
                  {"date": "not a date", "value": 20.1, "type": "PRICE_NAV"}
                ]}
                """,
                APPLICATION_JSON));

    var navs =
        client.publishedNavs(EUROPE_MIN_TE, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));

    assertThat(navs)
        .isEqualTo(
            new TreeMap<>(
                Map.of(
                    LocalDate.of(2026, 11, 25), new BigDecimal("20.5126"),
                    LocalDate.of(2026, 11, 26), new BigDecimal("20.6662"))));
  }

  @Test
  void aResponseWithoutTheIsinIsAnErrorNotAnEmptyHistory() {
    server
        .expect(
            requestTo(
                "https://api.bnpparibas-am.com/push-raw/navs/fast"
                    + "?currency=EUR&product_gids=LU1291099718&granularity=day"))
        .andRespond(withSuccess("{}", APPLICATION_JSON));

    assertThatThrownBy(
            () ->
                client.publishedNavs(
                    EUROPE_MIN_TE, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void refusesAFeedThatBelongsToAnotherIssuer() {
    var invescoFeed = new OfficialNavFeed("IE00BMDBMY19", INVESCO, null, "USD");

    assertThatThrownBy(
            () ->
                client.publishedNavs(
                    invescoFeed, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void isTheBnpParibasSource() {
    assertThat(client.source()).isEqualTo(BNP_PARIBAS);
  }
}
