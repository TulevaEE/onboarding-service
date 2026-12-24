package ee.tuleva.onboarding.investment.transaction.export;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderType.NAV;
import static ee.tuleva.onboarding.investment.transaction.OrderType.RISK;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.time.TestClockHolder.now;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.fund.FundAccounts;
import ee.tuleva.onboarding.investment.transaction.*;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;

class TransactionExportServiceTest {

  private static final short EXCEL_BUILT_IN_SHORT_DATE = 14;

  private final FundAccounts fundAccounts = testFundAccounts();
  private final TransactionExportService service = new TransactionExportService(fundAccounts);

  private static FundAccounts testFundAccounts() {
    var accounts = new java.util.EnumMap<TulevaFund, FundAccounts.Account>(TulevaFund.class);
    accounts.put(TKF100, new FundAccounts.Account("EE861010220306591229", "VP68168", "gw"));
    accounts.put(TUV100, new FundAccounts.Account("EE001234567890123410", "VP00003", "gw"));
    accounts.put(TUK75, new FundAccounts.Account("EE001234567890123475", "VP00001", "gw"));
    accounts.put(TUK00, new FundAccounts.Account("EE001234567890123400", "VP00002", "gw"));
    var fundAccounts = new FundAccounts();
    fundAccounts.setFunds(accounts);
    return fundAccounts;
  }

  @Test
  void generateOrdersExport_createsValidXlsx() throws Exception {
    var batch = buildBatch();

    var order1 = buildOrder(batch, TUV100, "IE00A", BUY, ETF, SEB, new BigDecimal("100000"), 500L);
    var order2 = buildOrder(batch, TUV100, "IE00B", SELL, ETF, SEB, new BigDecimal("50000"), 250L);
    var order3 = buildOrder(batch, TUV100, "LU00C", BUY, FUND, SEB, new BigDecimal("75000"), null);

    byte[] xlsx = service.generateOrdersExport(List.of(order1, order2, order3));

    assertThat(xlsx).isNotEmpty();

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var sheet = workbook.getSheetAt(0);
      assertThat(sheet.getSheetName()).isEqualTo("Orders");

      var headerRow = sheet.getRow(0);
      assertThat(headerRow.getCell(0).getStringCellValue()).isEqualTo("Fund");
      assertThat(headerRow.getCell(1).getStringCellValue()).isEqualTo("ISIN");
      assertThat(headerRow.getCell(2).getStringCellValue()).isEqualTo("Type");
      assertThat(headerRow.getCell(3).getStringCellValue()).isEqualTo("Instrument");
      assertThat(headerRow.getCell(4).getStringCellValue()).isEqualTo("Venue");
      assertThat(headerRow.getCell(5).getStringCellValue()).isEqualTo("Amount");
      assertThat(headerRow.getCell(6).getStringCellValue()).isEqualTo("Quantity");
      assertThat(headerRow.getCell(7).getStringCellValue()).isEqualTo("Settlement Date");

      var dataRow1 = sheet.getRow(1);
      assertThat(dataRow1.getCell(0).getStringCellValue()).isEqualTo("TUV100");
      assertThat(dataRow1.getCell(1).getStringCellValue()).isEqualTo("IE00A");
      assertThat(dataRow1.getCell(2).getStringCellValue()).isEqualTo("BUY");
      assertThat(dataRow1.getCell(5).getStringCellValue()).isEqualTo("100000");
      assertThat(dataRow1.getCell(6).getStringCellValue()).isEqualTo("500");

      assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(4);
    }
  }

  @Test
  void generateOrdersExport_withEmptyOrders_createsHeaderOnly() throws Exception {
    byte[] xlsx = service.generateOrdersExport(List.of());

    assertThat(xlsx).isNotEmpty();

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var sheet = workbook.getSheetAt(0);
      assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(1);
    }
  }

  @Test
  void generateSebFundExport_writesPreambleAndHeaderRows() {
    byte[] csv = service.generateSebFundExport(List.of(), new InstrumentDisplayNames(Map.of()));

    List<String> lines = csvLines(csv);

    assertThat(lines.get(0)).isEqualTo(";ORDER;;;;;;;;;;;;;");
    assertThat(lines.get(1)).isEqualTo(";Fund units;;;;;;;;;;;;;");
    assertThat(lines.get(2))
        .isEqualTo(
            "Original reference;Client name;Securities Acc ;Cash Acc;Currency;Transaction Type;"
                + "Trade Date;Settlement Date;Security Name;ISIN;Quantity;Price;"
                + "Transaction Sum;Transaction fee;Total Sum");
    assertThat(lines).hasSize(3);
  }

  @Test
  void generateSebFundExport_filtersOnlyFundOrdersAndWritesBuyRow() {
    var batch = buildBatch();

    var fundOrder =
        buildOrder(batch, TKF100, "LU00FUND", BUY, FUND, SEB, new BigDecimal("75000"), null);
    var etfOrder =
        buildOrder(batch, TKF100, "IE00ETF", BUY, ETF, SEB, new BigDecimal("100000"), 500L);

    var displayNames = new InstrumentDisplayNames(Map.of("LU00FUND", "SEB Fund X"));

    byte[] csv = service.generateSebFundExport(List.of(fundOrder, etfOrder), displayNames);

    List<String> lines = csvLines(csv);

    assertThat(lines).hasSize(4);
    assertThat(lines.get(3))
        .isEqualTo(
            fundOrder.getOrderUuid()
                + ";Tuleva Täiendav Kogumisfond;VP68168;EE861010220306591229;EUR;SUBS;;;"
                + "SEB Fund X;LU00FUND;;;75000;;");
  }

  @Test
  void generateSebFundExport_writesReDMAndQuantityForSellOrder() {
    var batch = buildBatch();
    var sellOrder =
        buildOrder(batch, TUV100, "LU00FUND", SELL, FUND, SEB, new BigDecimal("30000"), 2400L);

    byte[] csv =
        service.generateSebFundExport(
            List.of(sellOrder), new InstrumentDisplayNames(Map.of("LU00FUND", "SEB Fund X")));

    List<String> lines = csvLines(csv);

    assertThat(lines.get(3))
        .isEqualTo(
            sellOrder.getOrderUuid()
                + ";Tuleva III Samba Pensionifond;"
                + fundAccounts.securitiesAccount(TUV100)
                + ";"
                + fundAccounts.cashAccount(TUV100)
                + ";EUR;REDM;;;SEB Fund X;LU00FUND;2400;;;;");
  }

  @Test
  void generateSebFundExport_writesPensionFundCustodyAccounts() {
    var batch = buildBatch();
    var tuk75Order =
        buildOrder(batch, TUK75, "IE00FUND1", BUY, FUND, SEB, new BigDecimal("75000"), null);
    var tuk00Order =
        buildOrder(batch, TUK00, "IE00FUND2", BUY, FUND, SEB, new BigDecimal("50000"), null);

    byte[] csv =
        service.generateSebFundExport(
            List.of(tuk75Order, tuk00Order),
            new InstrumentDisplayNames(
                Map.of("IE00FUND1", "SEB Fund X", "IE00FUND2", "SEB Fund Y")));

    List<String> lines = csvLines(csv);

    assertThat(lines.get(3))
        .isEqualTo(
            tuk75Order.getOrderUuid()
                + ";Tuleva Maailma Aktsiate Pensionifond;"
                + fundAccounts.securitiesAccount(TUK75)
                + ";"
                + fundAccounts.cashAccount(TUK75)
                + ";EUR;SUBS;;;SEB Fund X;IE00FUND1;;;75000;;");
    assertThat(lines.get(4))
        .isEqualTo(
            tuk00Order.getOrderUuid()
                + ";Tuleva Maailma Võlakirjade Pensionifond;"
                + fundAccounts.securitiesAccount(TUK00)
                + ";"
                + fundAccounts.cashAccount(TUK00)
                + ";EUR;SUBS;;;SEB Fund Y;IE00FUND2;;;50000;;");
  }

  @Test
  void generateSebFundExport_refusesAFundOrderForAnInstrumentWithNoDisplayName() {
    var batch = buildBatch();
    var named =
        buildOrder(batch, TUK75, "IE00FUND1", BUY, FUND, SEB, new BigDecimal("75000"), null);
    var unnamed =
        buildOrder(batch, TUK00, "IE00FUND2", BUY, FUND, SEB, new BigDecimal("50000"), null);

    assertThatThrownBy(
            () ->
                service.generateSebFundExport(
                    List.of(named, unnamed),
                    new InstrumentDisplayNames(Map.of("IE00FUND1", "SEB Fund X"))))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void generateFtEtfExport_refusesAnFtOrderForAnInstrumentWithNoDisplayName() {
    var batch = buildBatch();
    var named = buildOrder(batch, TUK75, "IE00FT", BUY, ETF, FT, new BigDecimal("200000"), 800L);
    var unnamed =
        buildOrder(batch, TUV100, "IE00FU", SELL, ETF, FT, new BigDecimal("150000"), 600L);

    assertThatThrownBy(
            () ->
                service.generateFtEtfExport(
                    List.of(named, unnamed),
                    new InstrumentDisplayNames(Map.of("IE00FT", "iShares ESG MSCI")),
                    Map.of("IE00FT", "ESGM GY", "IE00FU", "ESGU GY"),
                    LocalDate.of(2026, 1, 15)))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  private List<String> csvLines(byte[] csv) {
    return List.of(new String(csv, UTF_8).split("\n", -1));
  }

  @Test
  void generateSebEtfExport_filtersSebEtfOrdersAndFormatsCorrectly() throws Exception {
    var batch = buildBatch();

    var sebEtfOrder =
        buildOrder(batch, TKF100, "IE00ETF", BUY, ETF, SEB, new BigDecimal("100000"), 500L);
    var ftEtfOrder =
        buildOrder(batch, TKF100, "IE00FT", BUY, ETF, FT, new BigDecimal("200000"), 1000L);
    var fundOrder =
        buildOrder(batch, TKF100, "LU00FUND", BUY, FUND, SEB, new BigDecimal("75000"), null);

    var ricByIsin = Map.of("IE00ETF", "ESGM.DE");

    byte[] xlsx =
        service.generateSebEtfExport(List.of(sebEtfOrder, ftEtfOrder, fundOrder), ricByIsin);

    assertThat(xlsx).isNotEmpty();

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var sheet = workbook.getSheetAt(0);
      assertThat(sheet.getSheetName()).isEqualTo("SEB ETF");

      var headerRow = sheet.getRow(0);
      assertThat(headerRow.getCell(0).getStringCellValue()).isEqualTo("Client Name");
      assertThat(headerRow.getCell(1).getStringCellValue()).isEqualTo("Account external no.");
      assertThat(headerRow.getCell(2).getStringCellValue()).isEqualTo("Instruction ISIN");
      assertThat(headerRow.getCell(3).getStringCellValue()).isEqualTo("RIC");
      assertThat(headerRow.getCell(4).getStringCellValue()).isEqualTo("Instruction type");
      assertThat(headerRow.getCell(5).getStringCellValue()).isEqualTo("Net amount");
      assertThat(headerRow.getCell(6).getStringCellValue()).isEqualTo("Quantity");
      assertThat(headerRow.getCell(7).getStringCellValue()).isEqualTo("Type");

      var dataRow = sheet.getRow(1);
      assertThat(dataRow.getCell(0).getStringCellValue()).isEqualTo("Tuleva Täiendav Kogumisfond");
      assertThat(dataRow.getCell(1).getStringCellValue()).isEqualTo("VP68168");
      assertThat(dataRow.getCell(2).getStringCellValue()).isEqualTo("IE00ETF");
      assertThat(dataRow.getCell(3).getStringCellValue()).isEqualTo("ESGM.DE");
      assertThat(dataRow.getCell(4).getStringCellValue()).isEqualTo("MOC");
      assertThat((long) dataRow.getCell(6).getNumericCellValue()).isEqualTo(500L);
      assertThat(dataRow.getCell(7).getStringCellValue()).isEqualTo("Buy");

      assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(2);
    }
  }

  @Test
  void generateSebEtfExport_writesEachOrdersOwnOrderTypeAsInstructionType() throws Exception {
    var batch = buildBatch();

    var navOrder =
        buildOrder(batch, TKF100, "IE00NAV", BUY, ETF, SEB, new BigDecimal("100000"), 500L);
    navOrder.setOrderType(NAV);
    var riskOrder =
        buildOrder(batch, TKF100, "IE00RISK", BUY, ETF, SEB, new BigDecimal("200000"), 1000L);
    riskOrder.setOrderType(RISK);
    var mocOrder =
        buildOrder(batch, TKF100, "IE00MOC", BUY, ETF, SEB, new BigDecimal("300000"), 1500L);

    byte[] xlsx = service.generateSebEtfExport(List.of(navOrder, riskOrder, mocOrder), Map.of());

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var sheet = workbook.getSheetAt(0);

      assertThat(sheet.getRow(1).getCell(4).getStringCellValue()).isEqualTo("NAV");
      assertThat(sheet.getRow(2).getCell(4).getStringCellValue()).isEqualTo("RISK");
      assertThat(sheet.getRow(3).getCell(4).getStringCellValue()).isEqualTo("MOC");
    }
  }

  @Test
  void generateFtEtfExport_aggregatesAcrossFundsAndFormatsCorrectly() throws Exception {
    var batch = buildBatch();
    var tradeDate = LocalDate.of(2026, 1, 15);
    var settlementDate = LocalDate.of(2026, 1, 20);

    var tkfOrder =
        buildOrder(batch, TKF100, "IE00FT", BUY, ETF, FT, new BigDecimal("100000"), 400L);
    var tukOrder = buildOrder(batch, TUK75, "IE00FT", BUY, ETF, FT, new BigDecimal("200000"), 800L);
    var tuvOrder =
        buildOrder(batch, TUV100, "IE00FT", BUY, ETF, FT, new BigDecimal("150000"), 600L);
    var sebOrder =
        buildOrder(batch, TKF100, "IE00SEB", BUY, ETF, SEB, new BigDecimal("50000"), 200L);

    var displayNames = new InstrumentDisplayNames(Map.of("IE00FT", "iShares ESG MSCI"));
    var bbgByIsin = Map.of("IE00FT", "ESGM GY");

    byte[] xlsx =
        service.generateFtEtfExport(
            List.of(tkfOrder, tukOrder, tuvOrder, sebOrder), displayNames, bbgByIsin, tradeDate);

    assertThat(xlsx).isNotEmpty();

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var sheet = workbook.getSheetAt(0);
      assertThat(sheet.getSheetName()).isEqualTo("Sheet1");

      var headerRow = sheet.getRow(0);
      assertThat(headerRow.getCell(0).getStringCellValue()).isEqualTo("Symbol");
      assertThat(headerRow.getCell(1).getStringCellValue()).isEqualTo("Side");
      assertThat(headerRow.getCell(2).getStringCellValue()).isEqualTo("QTY");
      assertThat(headerRow.getCell(3).getStringCellValue()).isEqualTo("TD");
      assertThat(headerRow.getCell(4).getStringCellValue()).isEqualTo("SD");
      assertThat(headerRow.getCell(5).getStringCellValue()).isEqualTo("ETF Name");
      assertThat(headerRow.getCell(6).getStringCellValue()).isEqualTo("ISIN");
      assertThat(headerRow.getCell(7).getStringCellValue())
          .isEqualTo("Approximate total size in EUR (for control purposes)");
      assertThat(headerRow.getCell(8).getStringCellValue())
          .isEqualTo("TULEVA ADDITIONAL INVESTMENT FUND");
      assertThat(headerRow.getCell(9).getStringCellValue())
          .isEqualTo("TULEVA MAAILMA AKTSIATE PENSIONIFOND");
      assertThat(headerRow.getCell(10).getStringCellValue())
          .isEqualTo("TULEVA III SAMBA PENSIONIFOND");

      var dataRow = sheet.getRow(1);
      assertThat(dataRow.getCell(0).getStringCellValue()).isEqualTo("ESGM GY");
      assertThat(dataRow.getCell(1).getStringCellValue()).isEqualTo("BUY");
      assertThat((long) dataRow.getCell(2).getNumericCellValue()).isEqualTo(1800L);
      assertThat(dataRow.getCell(3).getNumericCellValue())
          .isEqualTo(DateUtil.getExcelDate(tradeDate));
      assertThat(dataRow.getCell(4).getNumericCellValue())
          .isEqualTo(DateUtil.getExcelDate(settlementDate));
      assertThat(
              List.of(
                  dataRow.getCell(3).getCellStyle().getDataFormat(),
                  dataRow.getCell(4).getCellStyle().getDataFormat()))
          .containsExactly(EXCEL_BUILT_IN_SHORT_DATE, EXCEL_BUILT_IN_SHORT_DATE);
      assertThat(dataRow.getCell(5).getStringCellValue()).isEqualTo("iShares ESG MSCI");
      assertThat(dataRow.getCell(6).getStringCellValue()).isEqualTo("IE00FT");
      assertThat(dataRow.getCell(7).getNumericCellValue()).isEqualTo(450000.0);
      assertThat((long) dataRow.getCell(8).getNumericCellValue()).isEqualTo(400L);
      assertThat((long) dataRow.getCell(9).getNumericCellValue()).isEqualTo(800L);
      assertThat((long) dataRow.getCell(10).getNumericCellValue()).isEqualTo(600L);

      var totalRow = sheet.getRow(2);
      assertThat(totalRow.getCell(0)).isNull();
      assertThat(totalRow.getCell(6).getStringCellValue())
          .isEqualTo("Approximate total order size:");
      assertThat(totalRow.getCell(7).getNumericCellValue()).isEqualTo(450000.0);

      assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(3);
    }
  }

  @Test
  void generateFtEtfExport_leavesTheQuantityOfAFundWithoutAnOrderEmptyLikeTheGasFile()
      throws Exception {
    var batch = buildBatch();
    var order = buildOrder(batch, TUK75, "IE00FT", BUY, ETF, FT, new BigDecimal("200000"), 800L);

    byte[] xlsx =
        service.generateFtEtfExport(
            List.of(order),
            new InstrumentDisplayNames(Map.of("IE00FT", "iShares ESG MSCI")),
            Map.of("IE00FT", "ESGM GY"),
            LocalDate.of(2026, 11, 17));

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var dataRow = workbook.getSheetAt(0).getRow(1);
      assertThat(dataRow.getCell(8)).isNull();
      assertThat(dataRow.getCell(9).getNumericCellValue()).isEqualTo(800.0);
      assertThat(dataRow.getCell(10)).isNull();
    }
  }

  @Test
  void generateFtEtfExport_roundsEachQuantityToWholeUnitsLikeTheGasFile() throws Exception {
    var batch = buildBatch();
    var tkf = buildOrder(batch, TKF100, "IE00FT", BUY, ETF, FT, new BigDecimal("100000"), null);
    tkf.setOrderQuantity(new BigDecimal("100.500000"));
    var tuk75 = buildOrder(batch, TUK75, "IE00FT", BUY, ETF, FT, new BigDecimal("200000"), null);
    tuk75.setOrderQuantity(new BigDecimal("200.400000"));

    byte[] xlsx =
        service.generateFtEtfExport(
            List.of(tkf, tuk75),
            new InstrumentDisplayNames(Map.of("IE00FT", "iShares ESG MSCI")),
            Map.of("IE00FT", "ESGM GY"),
            LocalDate.of(2026, 11, 17));

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var dataRow = workbook.getSheetAt(0).getRow(1);
      assertThat(
              List.of(
                  dataRow.getCell(2).getNumericCellValue(),
                  dataRow.getCell(8).getNumericCellValue(),
                  dataRow.getCell(9).getNumericCellValue()))
          .containsExactly(301.0, 101.0, 200.0);
    }
  }

  @Test
  void generateFtEtfExport_withEmptyOrders_returnsEmptySheet() throws Exception {
    byte[] xlsx =
        service.generateFtEtfExport(
            List.of(), new InstrumentDisplayNames(Map.of()), Map.of(), LocalDate.of(2026, 1, 15));

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var sheet = workbook.getSheetAt(0);
      assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(2);
    }
  }

  @Test
  void generateUuidWorkbook_writesOneRowPerSebEtfAndFtOrder() throws Exception {
    var batch = buildBatch();

    var sebEtfOrder =
        buildOrder(batch, TKF100, "IE00ETF", BUY, ETF, SEB, new BigDecimal("100000"), 500L);
    var ftOrder =
        buildOrder(batch, TUV100, "IE00FT", SELL, ETF, FT, new BigDecimal("200000"), 800L);
    var sebFundOrder =
        buildOrder(batch, TKF100, "LU00FUND", BUY, FUND, SEB, new BigDecimal("75000"), null);

    byte[] xlsx = service.generateUuidWorkbook(List.of(sebEtfOrder, ftOrder, sebFundOrder));

    assertThat(xlsx).isNotEmpty();

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var sheet = workbook.getSheetAt(0);

      var headerRow = sheet.getRow(0);
      assertThat(headerRow.getCell(0).getStringCellValue()).isEqualTo("Client name");
      assertThat(headerRow.getCell(1).getStringCellValue()).isEqualTo("instrument_isin");
      assertThat(headerRow.getCell(2).getStringCellValue()).isEqualTo("transaction_type");
      assertThat(headerRow.getCell(3).getStringCellValue()).isEqualTo("order_quantity");
      assertThat(headerRow.getCell(4).getStringCellValue()).isEqualTo("order_amount");
      assertThat(headerRow.getCell(5).getStringCellValue()).isEqualTo("order_id");
      assertThat(headerRow.getCell(6).getStringCellValue()).isEqualTo("order_venue");

      var sebRow = sheet.getRow(1);
      assertThat(sebRow.getCell(0).getStringCellValue()).isEqualTo("Tuleva Täiendav Kogumisfond");
      assertThat(sebRow.getCell(1).getStringCellValue()).isEqualTo("IE00ETF");
      assertThat(sebRow.getCell(2).getStringCellValue()).isEqualTo("BUY");
      assertThat((long) sebRow.getCell(3).getNumericCellValue()).isEqualTo(500L);
      assertThat(sebRow.getCell(4).getNumericCellValue()).isEqualTo(100000.0);
      assertThat(sebRow.getCell(5).getStringCellValue())
          .isEqualTo(sebEtfOrder.getOrderUuid().toString());
      assertThat(sebRow.getCell(6).getStringCellValue()).isEqualTo("SEB");

      var ftRow = sheet.getRow(2);
      assertThat(ftRow.getCell(0).getStringCellValue()).isEqualTo("Tuleva III Samba Pensionifond");
      assertThat(ftRow.getCell(1).getStringCellValue()).isEqualTo("IE00FT");
      assertThat(ftRow.getCell(2).getStringCellValue()).isEqualTo("SELL");
      assertThat((long) ftRow.getCell(3).getNumericCellValue()).isEqualTo(800L);
      assertThat(ftRow.getCell(4).getNumericCellValue()).isEqualTo(200000.0);
      assertThat(ftRow.getCell(5).getStringCellValue())
          .isEqualTo(ftOrder.getOrderUuid().toString());
      assertThat(ftRow.getCell(6).getStringCellValue()).isEqualTo("FT");

      assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(3);
    }
  }

  @Test
  void generateUuidWorkbook_withEmptyOrders_returnsHeaderOnly() throws Exception {
    byte[] xlsx = service.generateUuidWorkbook(List.of());

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var sheet = workbook.getSheetAt(0);
      assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(1);
    }
  }

  private TransactionBatch buildBatch() {
    return TransactionBatch.builder()
        .id(1L)
        .status(BatchStatus.SENT)
        .createdBy("system")
        .createdAt(now)
        .build();
  }

  @Test
  void ftApproximateTotal_isTheTotalTheFtFileShows_ofTheFtOrdersOnly() throws Exception {
    var batch = buildBatch();
    var orders =
        List.of(
            buildOrder(batch, TUK75, "IE00FT", BUY, ETF, FT, new BigDecimal("200000.10"), 800L),
            buildOrder(batch, TUV100, "IE00FU", SELL, ETF, FT, new BigDecimal("150000.25"), 600L),
            buildOrder(batch, TKF100, "IE00SEB", BUY, ETF, SEB, new BigDecimal("50000"), 200L));

    byte[] xlsx =
        service.generateFtEtfExport(
            orders,
            new InstrumentDisplayNames(Map.of("IE00FT", "FT one", "IE00FU", "FT two")),
            Map.of(),
            LocalDate.of(2026, 1, 15));

    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      var totalRow = workbook.getSheetAt(0).getRow(3);
      assertThat(totalRow.getCell(7).getNumericCellValue())
          .isEqualTo(BrokerOrders.ftApproximateTotal(orders).doubleValue());
    }
    assertThat(BrokerOrders.ftApproximateTotal(orders)).isEqualByComparingTo("350000.35");
  }

  private TransactionOrder buildOrder(
      TransactionBatch batch,
      TulevaFund fund,
      String isin,
      TransactionType type,
      InstrumentType instrumentType,
      OrderVenue venue,
      BigDecimal amount,
      Long quantity) {
    return TransactionOrder.builder()
        .batch(batch)
        .fund(fund)
        .instrumentIsin(isin)
        .transactionType(type)
        .instrumentType(instrumentType)
        .orderVenue(venue)
        .orderAmount(amount)
        .orderQuantity(quantity == null ? null : BigDecimal.valueOf(quantity))
        .orderTimestamp(now)
        .expectedSettlementDate(LocalDate.of(2026, 1, 20))
        .createdAt(now)
        .build();
  }
}
