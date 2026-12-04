package ee.tuleva.onboarding.investment.transaction.export;

import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.FT_ETF;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.GENERIC_ORDERS;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.SEB_ETF;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.SEB_FUND;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.UUID_WORKBOOK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.OrderVenue;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExportFileTest {

  private static final Instant FIVE_PAST_MIDNIGHT_IN_TALLINN =
      Instant.parse("2026-08-10T21:05:03Z");

  @Test
  void theSebFundFileIsServedAsCsv() {
    assertThat(SEB_FUND.mimeType()).isEqualTo("text/csv");
    assertThat(SEB_FUND.downloadFileName(42L)).isEqualTo("batch-42-sebFundXlsx.csv");
    assertThat(SEB_FUND.driveLabel()).isEqualTo("SEB indeksfondid");
  }

  @Test
  void theFirstPackagesBrokerFilesCarryTheGasFileNames_datedInTallinnTime() {
    var firstPackage = FileStamp.firstPackage(FIVE_PAST_MIDNIGHT_IN_TALLINN);

    assertThat(SEB_FUND.fileName(firstPackage)).isEqualTo("SEB_FUND_ORDERS_11082026.csv");
    assertThat(SEB_ETF.fileName(firstPackage)).isEqualTo("SEB_ETF_tehingud_11082026.xlsx");
    assertThat(FT_ETF.fileName(firstPackage)).isEqualTo("FT_ETF_orders_11082026.xlsx");
    assertThat(UUID_WORKBOOK.fileName(firstPackage)).isEqualTo("Tehingud_UUID_20260811_0005.xlsx");
  }

  @Test
  void theDaysSecondAndLaterPackagesEndTheirFileNamesInThePackageNumber() {
    var secondPackage = new FileStamp(FIVE_PAST_MIDNIGHT_IN_TALLINN, 2);

    assertThat(SEB_FUND.fileName(secondPackage)).isEqualTo("SEB_FUND_ORDERS_11082026_2.csv");
    assertThat(SEB_ETF.fileName(secondPackage)).isEqualTo("SEB_ETF_tehingud_11082026_2.xlsx");
    assertThat(FT_ETF.fileName(secondPackage)).isEqualTo("FT_ETF_orders_11082026_2.xlsx");
    assertThat(UUID_WORKBOOK.fileName(secondPackage))
        .isEqualTo("Tehingud_UUID_20260811_0005_2.xlsx");
    assertThat(FT_ETF.fileName(new FileStamp(FIVE_PAST_MIDNIGHT_IN_TALLINN, 3)))
        .isEqualTo("FT_ETF_orders_11082026_3.xlsx");
  }

  @Test
  void aPackageIsNumberedFromOne() {
    assertThatThrownBy(() -> new FileStamp(FIVE_PAST_MIDNIGHT_IN_TALLINN, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void onlyTheFilesThatGoToABrokerAreListedAsBrokerFiles() {
    assertThat(ExportFile.brokerFiles()).doesNotContain(GENERIC_ORDERS);
    assertThat(ExportFile.byMetadataKey("sebFundXlsx")).contains(SEB_FUND);
    assertThat(ExportFile.byMetadataKey("nothingLikeThis")).isEmpty();
  }

  @Test
  void theInternalWorkbookRefusesToInventABrokerFileNameOrADriveLabel() {
    assertThatThrownBy(
            () -> GENERIC_ORDERS.fileName(FileStamp.firstPackage(FIVE_PAST_MIDNIGHT_IN_TALLINN)))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(GENERIC_ORDERS::driveLabel).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void eachBrokerFileTakesTheOrdersOfItsVenue_andTheInternalWorkbookTakesThemAll() {
    var ftEtf = order(InstrumentType.ETF, OrderVenue.FT);
    var sebEtf = order(InstrumentType.ETF, OrderVenue.SEB);
    var sebFund = order(InstrumentType.FUND, OrderVenue.SEB);
    var orders = List.of(ftEtf, sebEtf, sebFund);

    assertThat(orders.stream().filter(FT_ETF::takes)).containsExactly(ftEtf);
    assertThat(orders.stream().filter(SEB_ETF::takes)).containsExactly(sebEtf);
    assertThat(orders.stream().filter(SEB_FUND::takes)).containsExactly(sebFund);
    assertThat(orders.stream().filter(UUID_WORKBOOK::takes)).containsExactly(ftEtf, sebEtf);
    assertThat(orders.stream().filter(GENERIC_ORDERS::takes)).containsExactlyElementsOf(orders);
  }

  private static TransactionOrder order(InstrumentType type, OrderVenue venue) {
    return TransactionOrder.builder()
        .instrumentIsin("IE00TEST0001")
        .instrumentType(type)
        .orderVenue(venue)
        .build();
  }
}
