package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.DWS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.test.autoconfigure.RestClientTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;

@RestClientTest(DwsNavClient.class)
class DwsNavClientTest {

  private static final MediaType XLSX =
      MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
  private static final String EXPORT_URL =
      "https://etf.deutsche-am.com/etfdata/export/NOR/ENG/excel/product/composite/LU0476289540"
          + "/2026-11-20/2026-11-27?nav=True&index=True&aum=False&estg=False&interim=False"
          + "&kstg=False&monthlyperformance=True";

  @Autowired DwsNavClient client;

  @Autowired MockRestServiceServer server;

  @Test
  void readsTheDailyNavsOfTheIssuersExportForTheRequestedDays() throws IOException {
    server.expect(requestTo(EXPORT_URL)).andRespond(withSuccess(issuerExport(), XLSX));

    var navs =
        client.publishedNavs(feedIn("USD"), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27));

    assertThat(navs)
        .isEqualTo(
            new TreeMap<>(
                Map.of(
                    LocalDate.of(2026, 11, 20), new BigDecimal("116.4714"),
                    LocalDate.of(2026, 11, 23), new BigDecimal("119.2692"),
                    LocalDate.of(2026, 11, 24), new BigDecimal("119.164"),
                    LocalDate.of(2026, 11, 25), new BigDecimal("120.4274"),
                    LocalDate.of(2026, 11, 26), new BigDecimal("120.9844"))));
  }

  @Test
  void refusesAnExportWhoseCurrencyIsNotTheOneTheInstrumentIsConfiguredFor() throws IOException {
    server.expect(requestTo(EXPORT_URL)).andRespond(withSuccess(issuerExport(), XLSX));

    assertThatThrownBy(
            () ->
                client.publishedNavs(
                    feedIn("EUR"), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void anExportThatNamesNoCurrencyIsAnErrorNotADollarHistory() throws IOException {
    server.expect(requestTo(EXPORT_URL)).andRespond(withSuccess(exportWithoutCurrency(), XLSX));

    assertThatThrownBy(
            () ->
                client.publishedNavs(
                    feedIn("USD"), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void isTheDwsSource() {
    assertThat(client.source()).isEqualTo(DWS);
  }

  private static OfficialNavFeed feedIn(String currency) {
    return new OfficialNavFeed("LU0476289540", DWS, null, currency);
  }

  private static byte[] exportWithoutCurrency() throws IOException {
    try (var workbook = new XSSFWorkbook();
        var out = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet("NAV");
      var header = sheet.createRow(0);
      header.createCell(0).setCellValue("Date");
      header.createCell(1).setCellValue("NAV");
      var day = sheet.createRow(1);
      day.createCell(0).setCellValue("26.11.2026");
      day.createCell(1).setCellValue(120.9844);
      workbook.write(out);
      return out.toByteArray();
    }
  }

  private static byte[] issuerExport() throws IOException {
    return new ClassPathResource("officialnav/dws-nav-export-LU0476289540.xlsx")
        .getContentAsByteArray();
  }
}
