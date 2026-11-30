package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.INVESCO;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;

@RestClientTest(InvescoNavClient.class)
class InvescoNavClientTest {

  private static final MediaType XLSX =
      MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
  private static final OfficialNavFeed EMERGING_MARKETS =
      new OfficialNavFeed("IE00BMDBMY19", INVESCO, null, "USD");
  private static final double EXCEL_DAY_2026_11_27 = 46353;
  private static final double EXCEL_DAY_2026_11_26 = 46352;
  private static final double EXCEL_DAY_2026_11_25 = 46351;

  @Autowired InvescoNavClient client;

  @Autowired MockRestServiceServer server;

  @Test
  void readsTheNavColumnOfTheIssuersPerformanceSheetByItsExcelDatesSkippingRowsWithoutADateOrANav()
      throws IOException {
    server
        .expect(
            requestTo(
                "https://dng-api.invesco.com/cache/v1/accounts/en_LU/shareclasses/IE00BMDBMY19"
                    + "/performance?idType=isin"))
        .andRespond(withSuccess(performanceSheet(), XLSX));

    var navs =
        client.publishedNavs(
            EMERGING_MARKETS, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));

    assertThat(navs)
        .isEqualTo(
            new TreeMap<>(
                Map.of(
                    LocalDate.of(2026, 11, 26), new BigDecimal("51.50615"),
                    LocalDate.of(2026, 11, 27), new BigDecimal("52.41741"))));
  }

  @Test
  void aSheetWithoutADateAndNavHeaderIsAnErrorNotAnEmptyHistory() throws IOException {
    server
        .expect(
            requestTo(
                "https://dng-api.invesco.com/cache/v1/accounts/en_LU/shareclasses/IE00BMDBMY19"
                    + "/performance?idType=isin"))
        .andRespond(withSuccess(sheetWithoutHeader(), XLSX));

    assertThatThrownBy(
            () ->
                client.publishedNavs(
                    EMERGING_MARKETS, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void isTheInvescoSource() {
    assertThat(client.source()).isEqualTo(INVESCO);
  }

  private static byte[] sheetWithoutHeader() throws IOException {
    try (var workbook = new XSSFWorkbook();
        var out = new ByteArrayOutputStream()) {
      workbook.createSheet("Maintenance").createRow(0).createCell(0).setCellValue("Try later");
      workbook.write(out);
      return out.toByteArray();
    }
  }

  private static byte[] performanceSheet() throws IOException {
    try (var workbook = new XSSFWorkbook();
        var out = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet("Performance");
      sheet.createRow(1).createCell(0).setCellValue("Invesco MSCI Emerging Markets ETF Acc");
      var header = sheet.createRow(4);
      header.createCell(0).setCellValue("Date");
      header.createCell(1).setCellValue("Index");
      header.createCell(2).setCellValue("AUM");
      header.createCell(3).setCellValue("NAV");
      var newest = sheet.createRow(5);
      newest.createCell(0).setCellValue(EXCEL_DAY_2026_11_27);
      newest.createCell(1).setCellValue(2248.18862);
      newest.createCell(2).setCellValue(1.9132353618E8);
      newest.createCell(3).setCellValue(52.41741);
      var older = sheet.createRow(6);
      older.createCell(0).setCellValue(EXCEL_DAY_2026_11_26);
      older.createCell(1).setCellValue(2209.882686);
      older.createCell(2).setCellValue(1.8799746016E8);
      older.createCell(3).setCellValue(51.50615);
      var withoutNav = sheet.createRow(7);
      withoutNav.createCell(0).setCellValue(EXCEL_DAY_2026_11_25);
      withoutNav.createCell(3).setCellValue("n/a");
      sheet.createRow(9).createCell(0).setCellValue("Past performance is not a guide");
      workbook.write(out);
      return out.toByteArray();
    }
  }
}
