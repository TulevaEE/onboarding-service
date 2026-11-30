package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.AMUNDI;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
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

@RestClientTest(AmundiNavClient.class)
class AmundiNavClientTest {

  private static final long MIDNIGHT_UTC_2026_11_20 = 1795132800000L;
  private static final long MIDNIGHT_UTC_2026_11_23 = 1795392000000L;
  private static final long MIDNIGHT_UTC_2026_11_27 = 1795737600000L;

  @Autowired AmundiNavClient client;

  @Autowired MockRestServiceServer server;

  @Test
  void asksForTheOfficialNavHistoryOfTheRequestedDaysAndReadsItByUtcDate() {
    expectRequest()
        .andRespond(
            withSuccess(
                productsData(
                    "USD",
                    """
                    [{"date": %d, "data": 5.1564}, {"date": %d, "data": 5.4211},
                     {"date": %d, "data": null}, {"date": "yesterday", "data": 5.3}]
                    """
                        .formatted(
                            MIDNIGHT_UTC_2026_11_20,
                            MIDNIGHT_UTC_2026_11_23,
                            MIDNIGHT_UTC_2026_11_27)),
                APPLICATION_JSON));

    var navs =
        client.publishedNavs(feedIn("USD"), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27));

    assertThat(navs)
        .isEqualTo(
            new TreeMap<>(
                Map.of(
                    LocalDate.of(2026, 11, 20), new BigDecimal("5.1564"),
                    LocalDate.of(2026, 11, 23), new BigDecimal("5.4211"))));
  }

  @Test
  void refusesNavsOfAShareClassWhoseCurrencyIsNotTheOneTheInstrumentIsConfiguredFor() {
    expectRequest()
        .andRespond(
            withSuccess(
                productsData(
                    "USD", "[{\"date\": %d, \"data\": 5.1564}]".formatted(MIDNIGHT_UTC_2026_11_20)),
                APPLICATION_JSON));

    assertThatThrownBy(
            () ->
                client.publishedNavs(
                    feedIn("EUR"), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aResponseWithoutTheProductIsAnErrorNotAnEmptyHistory() {
    expectRequest().andRespond(withSuccess("{\"products\": []}", APPLICATION_JSON));

    assertThatThrownBy(
            () ->
                client.publishedNavs(
                    feedIn("USD"), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void isTheAmundiSource() {
    assertThat(client.source()).isEqualTo(AMUNDI);
  }

  private org.springframework.test.web.client.ResponseActions expectRequest() {
    return server
        .expect(requestTo("https://www.amundietf.lu/mapi/ProductAPI/getProductsData"))
        .andExpect(method(POST))
        .andExpect(
            content()
                .json(
                    """
                    {"context": {"countryCode": "LUX", "languageCode": "en",
                                 "userProfileName": "INSTIT"},
                     "productIds": ["IE000F60HVH9"],
                     "productType": "PRODUCT",
                     "historics": [{"indicator": "officialNav",
                                    "startDate": %d, "endDate": %d}]}
                    """
                        .formatted(MIDNIGHT_UTC_2026_11_20, MIDNIGHT_UTC_2026_11_27)));
  }

  private static OfficialNavFeed feedIn(String currency) {
    return new OfficialNavFeed("IE000F60HVH9", AMUNDI, null, currency);
  }

  private static String productsData(String currency, String historicalData) {
    return """
        {"products": [{
          "productId": "IE000F60HVH9",
          "productType": "PRODUCT",
          "currencies": {"CURRENCY": "%s", "BASE_CURRENCY": "%s"},
          "historics": [{"indicator": "officialNav", "historicalData": %s}]
        }]}
        """
        .formatted(currency, currency, historicalData);
  }
}
