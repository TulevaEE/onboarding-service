package ee.tuleva.onboarding.investment.transaction.export;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderType.MOC;
import static ee.tuleva.onboarding.investment.transaction.OrderType.NAV;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.UUID_WORKBOOK;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.fund.FundAccounts;
import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.OrderStatus;
import ee.tuleva.onboarding.investment.transaction.OrderVenue;
import ee.tuleva.onboarding.investment.transaction.TransactionBatch;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DayFilesFingerprintTest {

  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 1, 15);
  private static final LocalDate ETF_SETTLEMENT = LocalDate.of(2026, 1, 19);
  private static final Map<String, String> LABELS =
      Map.of(
          "IE00FT0000A1", "FT World ESG",
          "IE00SEB000C3", "SEB Emerging",
          "LU00FUND00E5", "SEB Fund E",
          "IE00FT0000D4", "FT Developed",
          "IE00SEB000F6", "SEB Frontier",
          "LU00FUND00G7", "SEB Fund G");
  private static final Map<String, String> RICS = Map.of("IE00SEB000C3", "SEM.DE");
  private static final Map<String, String> BBG_TICKERS = Map.of("IE00FT0000A1", "FTW GY");

  private final BrokerFileGenerator generator =
      new BrokerFileGenerator(new TransactionExportService(fundAccounts()));
  private final TransactionBatch batch =
      TransactionBatch.builder().id(1L).fund(TUK75).createdBy("system").build();

  @Test
  void theSameDayBuiltTwice_hasTheSameFingerprint() {
    assertThat(fingerprintOf(theDay())).isEqualTo(fingerprintOf(theDay()));
  }

  @Test
  void aChangedFtQuantity_changesTheFingerprint() {
    var theDay = theDay();
    var before = fingerprintOf(theDay);
    theDay.getFirst().setOrderQuantity(new BigDecimal("801"));

    assertThat(fingerprintOf(theDay)).isNotEqualTo(before);
  }

  @Test
  void aChangedSettlementDate_changesTheFingerprint() {
    var theDay = theDay();
    var before = fingerprintOf(theDay);
    theDay.getFirst().setExpectedSettlementDate(ETF_SETTLEMENT.plusDays(1));

    assertThat(fingerprintOf(theDay)).isNotEqualTo(before);
  }

  @Test
  void aChangedSebEtfQuantity_changesTheFingerprint() {
    var theDay = theDay();
    var before = fingerprintOf(theDay);
    theDay.get(1).setOrderQuantity(new BigDecimal("301"));

    assertThat(fingerprintOf(theDay)).isNotEqualTo(before);
  }

  @Test
  void aChangedSebFundAmount_changesTheFingerprint() {
    var theDay = theDay();
    var before = fingerprintOf(theDay);
    theDay.get(2).setOrderAmount(new BigDecimal("75000.51"));

    assertThat(fingerprintOf(theDay)).isNotEqualTo(before);
  }

  @Test
  void theSameOrdersReadInAnotherOrder_keepTheFingerprint() {
    var theDay = theDay();

    assertThat(fingerprintOf(theDay.reversed())).isEqualTo(fingerprintOf(theDay));
  }

  @Test
  void aChangedSebEtfInstructionType_keepsTheFingerprint() {
    var theDay = theDay();
    var before = fingerprintOf(theDay);
    theDay.get(1).setOrderType(NAV);

    assertThat(fingerprintOf(theDay)).isEqualTo(before);
  }

  @Test
  void theUuidWorkbook_isLeftOutOfTheFingerprint() {
    var files = new EnumMap<>(generator.generate(theDay(), LABELS, RICS, BBG_TICKERS, TRADE_DATE));
    var before = DayFilesFingerprint.of(files);
    files.put(UUID_WORKBOOK, new byte[] {1, 2, 3});

    assertThat(DayFilesFingerprint.of(files)).isEqualTo(before);
  }

  @Test
  void theFingerprint_isAHexSha256() {
    assertThat(fingerprintOf(theDay()).value()).matches("[0-9a-f]{64}");
  }

  private DayFilesFingerprint fingerprintOf(List<TransactionOrder> theDay) {
    return DayFilesFingerprint.of(
        generator.generate(theDay, LABELS, RICS, BBG_TICKERS, TRADE_DATE));
  }

  private List<TransactionOrder> theDay() {
    return List.of(
        order(
            "00000000-0000-0000-0000-00000000000a",
            "IE00FT0000A1",
            ETF,
            FT,
            "200000",
            "800",
            ETF_SETTLEMENT),
        order(
            "00000000-0000-0000-0000-00000000000b",
            "IE00SEB000C3",
            ETF,
            SEB,
            "30000",
            "300",
            ETF_SETTLEMENT),
        order(
            "00000000-0000-0000-0000-00000000000c",
            "LU00FUND00E5",
            FUND,
            SEB,
            "75000.50",
            null,
            LocalDate.of(2026, 1, 21)),
        order(
            "00000000-0000-0000-0000-00000000000d",
            "IE00FT0000D4",
            ETF,
            FT,
            "50000",
            "500",
            ETF_SETTLEMENT),
        order(
            "00000000-0000-0000-0000-00000000000e",
            "IE00SEB000F6",
            ETF,
            SEB,
            "20000",
            "200",
            ETF_SETTLEMENT),
        order(
            "00000000-0000-0000-0000-00000000000f",
            "LU00FUND00G7",
            FUND,
            SEB,
            "25000.25",
            null,
            LocalDate.of(2026, 1, 21)));
  }

  private TransactionOrder order(
      String orderUuid,
      String isin,
      InstrumentType instrumentType,
      OrderVenue venue,
      String amount,
      String quantity,
      LocalDate settlementDate) {
    return TransactionOrder.builder()
        .batch(batch)
        .fund(TUK75)
        .orderUuid(UUID.fromString(orderUuid))
        .instrumentIsin(isin)
        .transactionType(BUY)
        .instrumentType(instrumentType)
        .orderVenue(venue)
        .orderAmount(new BigDecimal(amount))
        .orderQuantity(quantity == null ? null : new BigDecimal(quantity))
        .orderType(MOC)
        .orderStatus(OrderStatus.SENT)
        .expectedSettlementDate(settlementDate)
        .build();
  }

  private static FundAccounts fundAccounts() {
    var accounts = new EnumMap<TulevaFund, FundAccounts.Account>(TulevaFund.class);
    accounts.put(TKF100, new FundAccounts.Account("EE001234567890123499", "VP00004", "gw"));
    accounts.put(TUV100, new FundAccounts.Account("EE001234567890123410", "VP00003", "gw"));
    accounts.put(TUK75, new FundAccounts.Account("EE001234567890123475", "VP00001", "gw"));
    accounts.put(TUK00, new FundAccounts.Account("EE001234567890123400", "VP00002", "gw"));
    var fundAccounts = new FundAccounts();
    fundAccounts.setFunds(accounts);
    return fundAccounts;
  }
}
