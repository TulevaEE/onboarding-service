package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.VANGUARD;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.SortedMap;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Component
class VanguardNavClient extends IssuerNavClient {

  private static final String GRAPHQL_URL = "https://www.vanguard.co.uk/gpx/graphql";
  private static final String CONSUMER_ID_HEADER = "x-consumer-id";
  private static final String UK_CONSUMER = "uk0";
  private static final String NAV_PRICES_QUERY =
      "query { funds(portIds: [\"%s\"]) { pricingDetails { navPrices(startDate: \"%s\","
          + " endDate: \"%s\", limit: 0) { items { price asOfDate currencyCode } } } } }";

  private final RestClient restClient;

  VanguardNavClient(RestClient.Builder restClientBuilder) {
    super(VANGUARD);
    this.restClient = restClientBuilder.build();
  }

  @Override
  SortedMap<LocalDate, BigDecimal> navsFor(OfficialNavFeed feed, LocalDate from, LocalDate to) {
    var query = NAV_PRICES_QUERY.formatted(feed.requireSourceId(), from, to);
    var response =
        restClient
            .post()
            .uri(GRAPHQL_URL)
            .header(CONSUMER_ID_HEADER, UK_CONSUMER)
            .contentType(APPLICATION_JSON)
            .accept(APPLICATION_JSON)
            .body(Map.of("query", query))
            .retrieve()
            .body(JsonNode.class);
    if (response == null
        || !response.path("errors").isMissingNode()
        || response.path("data").path("funds").isEmpty()) {
      throw new IllegalStateException(
          "Vanguard returned no fund for the id: isin="
              + feed.isin()
              + ", fundId="
              + feed.requireSourceId());
    }
    var prices =
        response
            .path("data")
            .path("funds")
            .valueStream()
            .flatMap(
                fund -> fund.path("pricingDetails").path("navPrices").path("items").valueStream())
            .toList();
    prices.forEach(price -> feed.requirePublishedIn(price.path("currencyCode").asString()));
    return prices.stream()
        .flatMap(price -> navOn(isoDate(price.path("asOfDate")), price.path("price")).stream())
        .collect(byNavDate());
  }
}
