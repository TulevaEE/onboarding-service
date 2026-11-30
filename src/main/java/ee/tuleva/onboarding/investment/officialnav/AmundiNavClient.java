package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.AMUNDI;
import static java.time.ZoneOffset.UTC;
import static java.util.stream.Collectors.toMap;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Component
class AmundiNavClient extends IssuerNavClient {

  private static final String PRODUCTS_DATA_URL =
      "https://www.amundietf.lu/mapi/ProductAPI/getProductsData";
  private static final String OFFICIAL_NAV = "officialNav";
  private static final Map<String, String> INSTITUTIONAL_LUXEMBOURG_CONTEXT =
      Map.of("countryCode", "LUX", "languageCode", "en", "userProfileName", "INSTIT");

  private final RestClient restClient;

  AmundiNavClient(RestClient.Builder restClientBuilder) {
    super(AMUNDI);
    this.restClient = restClientBuilder.build();
  }

  @Override
  SortedMap<LocalDate, BigDecimal> navsFor(OfficialNavFeed feed, LocalDate from, LocalDate to) {
    var response =
        restClient
            .post()
            .uri(PRODUCTS_DATA_URL)
            .contentType(APPLICATION_JSON)
            .accept(APPLICATION_JSON)
            .body(officialNavHistoryRequest(feed.isin(), from, to))
            .retrieve()
            .body(JsonNode.class);
    if (response == null) {
      return new TreeMap<>();
    }
    return response
        .path("products")
        .valueStream()
        .filter(product -> feed.isin().equals(product.path("productId").asString()))
        .findFirst()
        .map(product -> officialNavs(feed, product))
        .orElseGet(TreeMap::new);
  }

  private static Map<String, Object> officialNavHistoryRequest(
      String isin, LocalDate from, LocalDate to) {
    return Map.of(
        "context",
        INSTITUTIONAL_LUXEMBOURG_CONTEXT,
        "productIds",
        List.of(isin),
        "productType",
        "PRODUCT",
        "historics",
        List.of(
            Map.of(
                "indicator", OFFICIAL_NAV,
                "startDate", utcMidnightMillis(from),
                "endDate", utcMidnightMillis(to))));
  }

  private static SortedMap<LocalDate, BigDecimal> officialNavs(
      OfficialNavFeed feed, JsonNode product) {
    feed.requirePublishedIn(product.path("currencies").path("CURRENCY").asString());
    return product
        .path("historics")
        .valueStream()
        .filter(historic -> OFFICIAL_NAV.equals(historic.path("indicator").asString()))
        .flatMap(historic -> historic.path("historicalData").valueStream())
        .collect(
            toMap(
                point -> utcDate(point.path("date").asLong()),
                point -> point.path("data").decimalValue(),
                (first, second) -> first,
                TreeMap::new));
  }

  private static long utcMidnightMillis(LocalDate date) {
    return date.atStartOfDay(UTC).toInstant().toEpochMilli();
  }

  private static LocalDate utcDate(long epochMillis) {
    return Instant.ofEpochMilli(epochMillis).atZone(UTC).toLocalDate();
  }
}
