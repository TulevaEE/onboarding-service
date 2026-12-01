package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.INVESCO;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.SortedMap;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class InvescoNavClient extends IssuerNavClient {

  private static final String PERFORMANCE_SHEET_URL =
      "https://dng-api.invesco.com/cache/v1/accounts/en_LU/shareclasses/{isin}/performance"
          + "?idType=isin";

  private final RestClient restClient;

  InvescoNavClient(RestClient.Builder restClientBuilder) {
    super(INVESCO);
    this.restClient = restClientBuilder.build();
  }

  @Override
  SortedMap<LocalDate, BigDecimal> navsFor(OfficialNavFeed feed, LocalDate from, LocalDate to) {
    var sheet =
        restClient.get().uri(PERFORMANCE_SHEET_URL, feed.isin()).retrieve().body(byte[].class);
    if (sheet == null) {
      throw new IllegalStateException("Invesco returned no performance sheet: isin=" + feed.isin());
    }
    return NavSpreadsheet.navs(sheet);
  }
}
