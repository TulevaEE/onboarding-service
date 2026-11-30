package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.DWS;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.SortedMap;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class DwsNavClient extends IssuerNavClient {

  private static final String NAV_EXPORT_URL =
      "https://etf.deutsche-am.com/etfdata/export/NOR/ENG/excel/product/composite/{isin}/{from}/{to}"
          + "?nav=True&index=True&aum=False&estg=False&interim=False&kstg=False"
          + "&monthlyperformance=True";
  private static final String CURRENCY_LABEL = "Currency";

  private final RestClient restClient;

  DwsNavClient(RestClient.Builder restClientBuilder) {
    super(DWS);
    this.restClient = restClientBuilder.build();
  }

  @Override
  SortedMap<LocalDate, BigDecimal> navsFor(OfficialNavFeed feed, LocalDate from, LocalDate to) {
    var export =
        restClient.get().uri(NAV_EXPORT_URL, feed.isin(), from, to).retrieve().body(byte[].class);
    if (export == null) {
      throw new IllegalStateException("DWS returned no NAV export: isin=" + feed.isin());
    }
    feed.requirePublishedIn(
        NavSpreadsheet.valueLabelled(export, CURRENCY_LABEL)
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "DWS NAV export names no currency: isin=" + feed.isin())));
    return NavSpreadsheet.navs(export);
  }
}
