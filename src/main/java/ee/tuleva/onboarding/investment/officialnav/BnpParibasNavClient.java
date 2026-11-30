package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.BNP_PARIBAS;
import static java.util.stream.Collectors.toMap;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.SortedMap;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Component
class BnpParibasNavClient extends IssuerNavClient {

  private static final String NAV_HISTORY_URL =
      "https://api.bnpparibas-am.com/push-raw/navs/fast"
          + "?currency={currency}&product_gids={isin}&granularity=day";
  private static final String NAV_TYPE = "PRICE_NAV";

  private final RestClient restClient;

  BnpParibasNavClient(RestClient.Builder restClientBuilder) {
    super(BNP_PARIBAS);
    this.restClient = restClientBuilder.build();
  }

  @Override
  SortedMap<LocalDate, BigDecimal> navsFor(OfficialNavFeed feed, LocalDate from, LocalDate to) {
    var history =
        restClient
            .get()
            .uri(NAV_HISTORY_URL, feed.currency(), feed.isin())
            .accept(APPLICATION_JSON)
            .retrieve()
            .body(JsonNode.class);
    if (history == null) {
      return new TreeMap<>();
    }
    return history
        .path(feed.isin())
        .valueStream()
        .filter(nav -> NAV_TYPE.equals(nav.path("type").asString()))
        .collect(
            toMap(
                nav -> LocalDate.parse(nav.path("date").asString()),
                nav -> nav.path("value").decimalValue(),
                (first, second) -> first,
                TreeMap::new));
  }
}
