package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.instrument.InstrumentReferenceFixture.instrument;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.CONFIRMED;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderType.MOC;
import static ee.tuleva.onboarding.investment.transaction.OrderType.NAV;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.fund.FundAccounts;
import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.transaction.export.BrokerFileGenerator;
import ee.tuleva.onboarding.investment.transaction.export.CustodianOrderEmailSender;
import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.investment.transaction.export.DayPackage;
import ee.tuleva.onboarding.investment.transaction.export.FileStamp;
import ee.tuleva.onboarding.investment.transaction.export.GoogleDriveProperties;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmail;
import ee.tuleva.onboarding.investment.transaction.export.TransactionExportService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

@ExtendWith(MockitoExtension.class)
class TransactionBatchFinalizerDayFilesTest {

  private static final Instant SENT_AT = Instant.parse("2026-01-15T10:00:00Z");
  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 1, 15);
  private static final LocalDate ETF_SETTLEMENT = LocalDate.of(2026, 1, 19);
  private static final LocalDate FUND_SETTLEMENT = LocalDate.of(2026, 1, 21);
  private static final OrderSender SENDER =
      new OrderSender("fundmanager@tuleva.ee", "Fund Manager");

  private static final UUID FT_BUY_TUK75 = UUID.fromString("00000000-0000-0000-0000-00000000000a");
  private static final UUID FT_SELL_TUK75 = UUID.fromString("00000000-0000-0000-0000-00000000000b");
  private static final UUID SEB_ETF_SELL_TUK75 =
      UUID.fromString("00000000-0000-0000-0000-00000000000c");
  private static final UUID SEB_FUND_BUY_TUK75 =
      UUID.fromString("00000000-0000-0000-0000-00000000000d");
  private static final UUID FT_BUY_TUV100 = UUID.fromString("00000000-0000-0000-0000-00000000000e");
  private static final UUID SEB_ETF_BUY_TUV100 =
      UUID.fromString("00000000-0000-0000-0000-00000000000f");
  private static final UUID SEB_FUND_SELL_TUV100 =
      UUID.fromString("00000000-0000-0000-0000-000000000010");

  @Mock private TransactionOrderRepository orderRepository;
  @Mock private TransactionBatchRepository batchRepository;
  @Mock private TransactionAuditEventRepository auditEventRepository;
  @Mock private SettlementDateCalculator settlementDateCalculator;
  @Mock private ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;
  @Mock private InstrumentReferenceRepository instruments;
  @Mock private ApplicationEventPublisher eventPublisher;
  @Mock private GoogleDriveProperties driveProperties;
  @Mock private CustodianOrderEmailSender custodianOrderEmailSender;
  @Mock private PositionPriceResolver positionPriceResolver;
  @Mock private PlatformTransactionManager transactionManager;
  @Mock private OrderSends orderSends;

  private DayFilesBuilder dayFilesBuilder;
  private TransactionBatchFinalizer finalizer;

  @BeforeEach
  void setUp() {
    var exportService = new TransactionExportService(fundAccounts());
    dayFilesBuilder =
        new DayFilesBuilder(
            orderRepository,
            settlementDateCalculator,
            new BrokerFileGenerator(exportService),
            new InstrumentNamesLookup(modelPortfolioAllocationRepository, instruments),
            new TransactionOrderFactory(
                positionPriceResolver, new OrderRouter(mock(InstrumentReferenceService.class))));
    finalizer =
        new TransactionBatchFinalizer(
            orderRepository,
            batchRepository,
            auditEventRepository,
            dayFilesBuilder,
            exportService,
            eventPublisher,
            driveProperties,
            null,
            custodianOrderEmailSender,
            orderSends,
            transactionManager,
            Clock.fixed(SENT_AT, ZoneOffset.UTC));
  }

  @Test
  void aDayOfFtSebEtfAndSebFundOrders_storesTheseCellValuesInTheDaysFiles() throws IOException {
    var tuk75 = confirmedBatch(1L, TUK75);
    var tuv100 = confirmedBatch(2L, TUV100);
    givenTheDaysOrders(tuk75, tuv100);
    givenTheOrderEmailIsPrepared();

    finalizer.finalizeConfirmedBatches(List.of(tuk75, tuv100), SENDER);

    assertThat(csvRows(stored(tuk75, "sebFundXlsx")))
        .containsExactly(
            row("", "ORDER", "", "", "", "", "", "", "", "", "", "", "", "", ""),
            row("", "Fund units", "", "", "", "", "", "", "", "", "", "", "", "", ""),
            row(
                "Original reference",
                "Client name",
                "Securities Acc ",
                "Cash Acc",
                "Currency",
                "Transaction Type",
                "Trade Date",
                "Settlement Date",
                "Security Name",
                "ISIN",
                "Quantity",
                "Price",
                "Transaction Sum",
                "Transaction fee",
                "Total Sum"),
            row(
                SEB_FUND_BUY_TUK75.toString(),
                "Tuleva Maailma Aktsiate Pensionifond",
                "VP00001",
                "EE001234567890123475",
                "EUR",
                "SUBS",
                "",
                "",
                "Index Fund E",
                "LU00FUND00E5",
                "",
                "",
                "75000.50",
                "",
                ""),
            row(
                SEB_FUND_SELL_TUV100.toString(),
                "Tuleva III Samba Pensionifond",
                "VP00003",
                "EE001234567890123410",
                "EUR",
                "REDM",
                "",
                "",
                "Index Fund F",
                "LU00FUND00F6",
                "1234.567",
                "",
                "",
                "",
                ""));
    assertThat(xlsxRows(stored(tuk75, "sebEtfXlsx")))
        .containsExactly(
            row(
                "Client Name",
                "Account external no.",
                "Instruction ISIN",
                "RIC",
                "Instruction type",
                "Net amount",
                "Quantity",
                "Type"),
            row(
                "Tuleva Maailma Aktsiate Pensionifond",
                "VP00001",
                "IE00SEB000D4",
                "SSC.DE",
                "NAV",
                "",
                "50",
                "Sell"),
            row(
                "Tuleva III Samba Pensionifond",
                "VP00003",
                "IE00SEB000C3",
                "SEM.DE",
                "MOC",
                "",
                "300",
                "Buy"));
    assertThat(xlsxRows(stored(tuk75, "ftEtfXlsx")))
        .containsExactly(
            row(
                "Symbol",
                "Side",
                "QTY",
                "TD",
                "SD",
                "ETF Name",
                "ISIN",
                "Approximate total size in EUR (for control purposes)",
                "TULEVA ADDITIONAL INVESTMENT FUND",
                "TULEVA MAAILMA AKTSIATE PENSIONIFOND",
                "TULEVA III SAMBA PENSIONIFOND"),
            row(
                "FTW GY",
                "BUY",
                "1400",
                "2026-01-15",
                "2026-01-19",
                "FT World ESG",
                "IE00FT0000A1",
                "350000",
                "",
                "800",
                "600"),
            row(
                "FTE GY",
                "SELL",
                "120",
                "2026-01-15",
                "2026-01-19",
                "FT Europe",
                "IE00FT0000B2",
                "9000",
                "",
                "120"),
            row("", "", "", "", "", "", "Approximate total order size:", "359000"));
    assertThat(xlsxRows(stored(tuk75, "uuidWorkbookXlsx")))
        .containsExactly(
            row(
                "Client name",
                "instrument_isin",
                "transaction_type",
                "order_quantity",
                "order_amount",
                "order_id",
                "order_venue"),
            row(
                "Tuleva Maailma Aktsiate Pensionifond",
                "IE00FT0000A1",
                "BUY",
                "800",
                "200000",
                FT_BUY_TUK75.toString(),
                "FT"),
            row(
                "Tuleva Maailma Aktsiate Pensionifond",
                "IE00FT0000B2",
                "SELL",
                "120",
                "9000",
                FT_SELL_TUK75.toString(),
                "FT"),
            row(
                "Tuleva Maailma Aktsiate Pensionifond",
                "IE00SEB000D4",
                "SELL",
                "50",
                "5000",
                SEB_ETF_SELL_TUK75.toString(),
                "SEB"),
            row(
                "Tuleva III Samba Pensionifond",
                "IE00FT0000A1",
                "BUY",
                "600",
                "150000",
                FT_BUY_TUV100.toString(),
                "FT"),
            row(
                "Tuleva III Samba Pensionifond",
                "IE00SEB000C3",
                "BUY",
                "300",
                "30000",
                SEB_ETF_BUY_TUV100.toString(),
                "SEB"));
    assertThat(xlsxRows(stored(tuk75, "xlsxExport")))
        .containsExactly(
            row(
                "Fund",
                "ISIN",
                "Type",
                "Instrument",
                "Venue",
                "Amount",
                "Quantity",
                "Settlement Date"),
            row("TUK75", "IE00FT0000A1", "BUY", "ETF", "FT", "200000", "800", "2026-01-19"),
            row("TUK75", "IE00FT0000B2", "SELL", "ETF", "FT", "9000", "120", "2026-01-19"),
            row("TUK75", "IE00SEB000D4", "SELL", "ETF", "SEB", "5000", "50", "2026-01-19"),
            row("TUK75", "LU00FUND00E5", "BUY", "FUND", "SEB", "75000.50", "", "2026-01-21"));
    assertThat(xlsxRows(stored(tuv100, "xlsxExport")))
        .containsExactly(
            row(
                "Fund",
                "ISIN",
                "Type",
                "Instrument",
                "Venue",
                "Amount",
                "Quantity",
                "Settlement Date"),
            row("TUV100", "IE00FT0000A1", "BUY", "ETF", "FT", "150000", "600", "2026-01-19"),
            row("TUV100", "IE00SEB000C3", "BUY", "ETF", "SEB", "30000", "300", "2026-01-19"),
            row(
                "TUV100",
                "LU00FUND00F6",
                "SELL",
                "FUND",
                "SEB",
                "12000",
                "1234.567",
                "2026-01-21"));
    for (String brokerFile :
        List.of("sebFundXlsx", "sebEtfXlsx", "ftEtfXlsx", "uuidWorkbookXlsx")) {
      assertThat(stored(tuv100, brokerFile)).isEqualTo(stored(tuk75, brokerFile));
    }
  }

  @Test
  void aSendWhoseFilesStillMatchTheConfirmedFingerprint_goesThrough() {
    var tuk75 = confirmedBatch(1L, TUK75);
    var tuv100 = confirmedBatch(2L, TUV100);
    givenTheDaysOrders(tuk75, tuv100);
    givenTheOrderEmailIsPrepared();
    var confirmedFingerprint = previewedFingerprint(tuk75, tuv100);

    finalizer.finalizeConfirmedBatches(List.of(tuk75, tuv100), SENDER, confirmedFingerprint);

    assertThat(List.of(tuk75, tuv100)).extracting(TransactionBatch::getStatus).containsOnly(SENT);
    then(custodianOrderEmailSender).should().prepareSend(anyLong(), any());
  }

  @Test
  void aSendWhoseFilesChangedSinceTheConfirmedFingerprint_isRefusedAndSendsNothing() {
    var tuk75 = confirmedBatch(1L, TUK75);
    var tuv100 = confirmedBatch(2L, TUV100);
    givenTheDaysOrders(tuk75, tuv100);
    var confirmedFingerprint = previewedFingerprint(tuk75, tuv100);
    orderRepository.findByBatchId(1L).getFirst().setOrderQuantity(new BigDecimal("801"));

    assertThatThrownBy(
            () ->
                finalizer.finalizeConfirmedBatches(
                    List.of(tuk75, tuv100), SENDER, confirmedFingerprint))
        .isInstanceOf(TransactionBatchRefusedException.class);

    assertThat(List.of(tuk75, tuv100))
        .extracting(TransactionBatch::getStatus)
        .containsOnly(CONFIRMED);
    assertThat(orderRepository.findByBatchId(1L))
        .extracting(TransactionOrder::getOrderStatus)
        .containsOnly(OrderStatus.DRAFT);
    then(orderRepository).should(never()).saveAll(any());
    then(batchRepository).shouldHaveNoInteractions();
    then(custodianOrderEmailSender).shouldHaveNoInteractions();
    then(eventPublisher).shouldHaveNoInteractions();
  }

  @Test
  void aTokenSendIsRecordedWithTheFingerprintItWasConfirmedAgainst_andNoDashboardPackage() {
    var tuk75 = confirmedBatch(1L, TUK75);
    var tuv100 = confirmedBatch(2L, TUV100);
    givenTheDaysOrders(tuk75, tuv100);
    givenTheOrderEmailIsPrepared();
    var confirmedFingerprint = previewedFingerprint(tuk75, tuv100);

    finalizer.finalizeConfirmedBatches(List.of(tuk75, tuv100), SENDER, confirmedFingerprint);

    then(orderSends)
        .should()
        .record(
            new OrderSend(
                TRADE_DATE,
                SENT_AT,
                1,
                confirmedFingerprint.value(),
                SENDER,
                List.of(1L, 2L),
                null,
                SENT_AT));
  }

  @Test
  void
      aSendTheDashboardConfirmed_goesOutAsItsPackage_fromTheStatedPerson_withItsEvidenceRecorded() {
    var tuk75 = confirmedBatch(1L, TUK75);
    var tuv100 = confirmedBatch(2L, TUV100);
    givenTheDaysOrders(tuk75, tuv100);
    givenTheOrderEmailIsPrepared();
    given(orderSends.record(any())).willReturn(41L);
    var send = dashboardSend(previewedFingerprint(tuk75, tuv100));

    finalizer.finalizeConfirmedOnTheDashboard(List.of(tuk75, tuv100), send);

    var secondPackage = new FileStamp(SENT_AT, 2);
    then(orderSends)
        .should()
        .record(
            new OrderSend(
                TRADE_DATE,
                SENT_AT,
                2,
                send.confirmedFingerprint(),
                new OrderSender("staff1@tuleva.ee", "Fund Manager"),
                List.of(1L, 2L),
                new DashboardPackage("package-17", 3L, "staff2@tuleva.ee", "statement-1"),
                SENT_AT));
    then(custodianOrderEmailSender)
        .should()
        .prepareSend(
            eq(41L),
            argThat(
                day ->
                    day.dayPackage()
                            .equals(
                                new DayPackage(
                                    secondPackage, 3L, Map.of(OrderEmail.FT, "The sender's text")))
                        && day.sender()
                            .equals(new OrderSender("staff1@tuleva.ee", "Fund Manager"))));
    assertThat(List.of(tuk75, tuv100)).extracting(TransactionBatch::getStatus).containsOnly(SENT);
    then(auditEventRepository)
        .should(org.mockito.Mockito.times(2))
        .save(
            argThat(
                event ->
                    event.getPayload().get("orderSendId").equals(41L)
                        && event.getPayload().get("packageNumber").equals(2)
                        && event.getPayload().get("dashboard").equals(send.evidence())));
  }

  @Test
  void aSendTheDashboardConfirmedWhoseFilesChangedSinceItsFingerprint_isRefusedAndRecordsNothing() {
    var tuk75 = confirmedBatch(1L, TUK75);
    var tuv100 = confirmedBatch(2L, TUV100);
    givenTheDaysOrders(tuk75, tuv100);
    var send = dashboardSend(previewedFingerprint(tuk75, tuv100));
    orderRepository.findByBatchId(1L).getFirst().setOrderQuantity(new BigDecimal("801"));

    assertThatThrownBy(
            () -> finalizer.finalizeConfirmedOnTheDashboard(List.of(tuk75, tuv100), send))
        .isInstanceOf(TransactionBatchRefusedException.class);

    then(orderSends).shouldHaveNoInteractions();
    then(custodianOrderEmailSender).shouldHaveNoInteractions();
    assertThat(List.of(tuk75, tuv100))
        .extracting(TransactionBatch::getStatus)
        .containsOnly(CONFIRMED);
  }

  @Test
  void theSameDashboardPackageVersionSentTwice_isRefused() {
    var tuk75 = confirmedBatch(1L, TUK75);
    var tuv100 = confirmedBatch(2L, TUV100);
    givenTheDaysOrders(tuk75, tuv100);
    given(orderSends.record(any()))
        .willThrow(new org.springframework.dao.DuplicateKeyException("already sent"));
    var send = dashboardSend(previewedFingerprint(tuk75, tuv100));

    assertThatThrownBy(
            () -> finalizer.finalizeConfirmedOnTheDashboard(List.of(tuk75, tuv100), send))
        .isInstanceOf(TransactionBatchRefusedException.class);

    then(custodianOrderEmailSender).shouldHaveNoInteractions();
  }

  private static DashboardSend dashboardSend(DayFilesFingerprint confirmedFingerprint) {
    return new DashboardSend(
        new Actor.StatementOperator("staff1@tuleva.ee", "Fund Manager", "statement-1"),
        confirmedFingerprint.value(),
        2,
        Map.of(OrderEmail.FT, "The sender's text"),
        new DashboardConfirmations(
            "package-17",
            3L,
            new DashboardConfirmations.Confirmation(
                "staff2@tuleva.ee", "Portfolio Manager", Instant.parse("2026-01-15T09:44:00Z")),
            new DashboardConfirmations.Confirmation(
                "staff1@tuleva.ee", "Fund Manager", Instant.parse("2026-01-15T09:58:00Z"))));
  }

  private DayFilesFingerprint previewedFingerprint(TransactionBatch... batches) {
    return DayFilesFingerprint.of(dayFilesBuilder.build(List.of(batches), SENT_AT).brokerFiles());
  }

  private void givenTheDaysOrders(TransactionBatch tuk75, TransactionBatch tuv100) {
    given(orderRepository.findByBatchId(1L))
        .willReturn(
            List.of(
                order(tuk75, FT_BUY_TUK75, "IE00FT0000A1", BUY, ETF, FT, "200000", "800", MOC),
                order(tuk75, FT_SELL_TUK75, "IE00FT0000B2", SELL, ETF, FT, "9000", "120", MOC),
                order(tuk75, SEB_ETF_SELL_TUK75, "IE00SEB000D4", SELL, ETF, SEB, "5000", "50", NAV),
                order(
                    tuk75,
                    SEB_FUND_BUY_TUK75,
                    "LU00FUND00E5",
                    BUY,
                    FUND,
                    SEB,
                    "75000.50",
                    null,
                    MOC)));
    given(orderRepository.findByBatchId(2L))
        .willReturn(
            List.of(
                order(tuv100, FT_BUY_TUV100, "IE00FT0000A1", BUY, ETF, FT, "150000", "600", MOC),
                order(
                    tuv100, SEB_ETF_BUY_TUV100, "IE00SEB000C3", BUY, ETF, SEB, "30000", "300", MOC),
                order(
                    tuv100,
                    SEB_FUND_SELL_TUV100,
                    "LU00FUND00F6",
                    SELL,
                    FUND,
                    SEB,
                    "12000",
                    "1234.567",
                    MOC)));
    given(settlementDateCalculator.calculateSettlementDate(eq(SENT_AT), eq(ETF), any()))
        .willReturn(ETF_SETTLEMENT);
    given(settlementDateCalculator.calculateSettlementDate(eq(SENT_AT), eq(FUND), any()))
        .willReturn(FUND_SETTLEMENT);
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, TRADE_DATE))
        .willReturn(
            List.of(
                allocation(TUK75, "IE00FT0000A1", "FTW.DE", "FTW GY"),
                allocation(TUK75, "IE00FT0000B2", "FTE.DE", "FTE GY"),
                allocation(TUK75, "IE00SEB000D4", "SSC.DE", "SSC GY"),
                allocation(TUK75, "LU00FUND00E5", null, null)));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, TRADE_DATE))
        .willReturn(
            List.of(
                allocation(TUV100, "IE00FT0000A1", "FTW.DE", "FTW GY"),
                allocation(TUV100, "IE00SEB000C3", "SEM.DE", "SEM GY"),
                allocation(TUV100, "LU00FUND00F6", null, null)));
    givenTheReferenceNames(
        Map.of(
            "IE00FT0000A1", "FT World ESG",
            "IE00FT0000B2", "FT Europe",
            "IE00SEB000D4", "SEB Small Cap",
            "LU00FUND00E5", "Index Fund E",
            "IE00SEB000C3", "SEB Emerging",
            "LU00FUND00F6", "Index Fund F"));
  }

  private void givenTheReferenceNames(Map<String, String> displayNamesByIsin) {
    displayNamesByIsin.forEach(
        (isin, displayName) ->
            given(instruments.findByIsin(isin))
                .willReturn(Optional.of(instrument(isin).displayName(displayName).build())));
  }

  private void givenTheOrderEmailIsPrepared() {
    given(custodianOrderEmailSender.prepareSend(anyLong(), any())).willReturn(() -> {});
  }

  private static TransactionBatch confirmedBatch(Long id, TulevaFund fund) {
    return TransactionBatch.builder()
        .id(id)
        .fund(fund)
        .status(CONFIRMED)
        .createdBy("system")
        .createdAt(Instant.parse("2026-01-15T07:00:00Z"))
        .confirmedBy("operator-7")
        .metadata(new HashMap<>())
        .build();
  }

  private static TransactionOrder order(
      TransactionBatch batch,
      UUID orderUuid,
      String isin,
      TransactionType transactionType,
      InstrumentType instrumentType,
      OrderVenue venue,
      String amount,
      String quantity,
      OrderType orderType) {
    return TransactionOrder.builder()
        .batch(batch)
        .fund(batch.getFund())
        .orderUuid(orderUuid)
        .instrumentIsin(isin)
        .transactionType(transactionType)
        .instrumentType(instrumentType)
        .orderVenue(venue)
        .orderAmount(new BigDecimal(amount))
        .orderQuantity(quantity == null ? null : new BigDecimal(quantity))
        .orderType(orderType)
        .orderStatus(OrderStatus.DRAFT)
        .build();
  }

  private static ModelPortfolioAllocation allocation(
      TulevaFund fund, String isin, String ticker, String bbgTicker) {
    return ModelPortfolioAllocation.builder()
        .fund(fund)
        .isin(isin)
        .label("Model portfolio label, not the instrument's name")
        .ticker(ticker)
        .bbgTicker(bbgTicker)
        .weight(new BigDecimal("0.25"))
        .effectiveDate(LocalDate.of(2026, 1, 1))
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

  private static byte[] stored(TransactionBatch batch, String metadataKey) {
    return Base64.getDecoder().decode((String) batch.getMetadata().get(metadataKey));
  }

  private static List<String> row(String... cells) {
    return List.of(cells);
  }

  private static List<List<String>> csvRows(byte[] csv) {
    return Arrays.stream(new String(csv, UTF_8).split("\n"))
        .map(line -> List.of(line.split(";", -1)))
        .toList();
  }

  private static List<List<String>> xlsxRows(byte[] xlsx) throws IOException {
    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      Sheet sheet = workbook.getSheetAt(0);
      return IntStream.rangeClosed(0, sheet.getLastRowNum())
          .mapToObj(sheet::getRow)
          .map(TransactionBatchFinalizerDayFilesTest::cellValues)
          .toList();
    }
  }

  private static List<String> cellValues(Row row) {
    return IntStream.range(0, row.getLastCellNum())
        .mapToObj(row::getCell)
        .map(TransactionBatchFinalizerDayFilesTest::cellValue)
        .toList();
  }

  private static String cellValue(Cell cell) {
    if (cell == null || cell.getCellType() == CellType.BLANK) {
      return "";
    }
    if (cell.getCellType() == CellType.STRING) {
      return cell.getStringCellValue();
    }
    if (DateUtil.isCellDateFormatted(cell)) {
      return cell.getLocalDateTimeCellValue().toLocalDate().toString();
    }
    return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
  }
}
