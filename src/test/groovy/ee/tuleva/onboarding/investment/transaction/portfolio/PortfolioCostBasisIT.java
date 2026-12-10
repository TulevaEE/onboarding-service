package ee.tuleva.onboarding.investment.transaction.portfolio;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.config.SharedIntegrationContext;
import ee.tuleva.onboarding.investment.transaction.CorrectionApproval;
import ee.tuleva.onboarding.investment.transaction.DashboardConfirmations.Confirmation;
import ee.tuleva.onboarding.investment.transaction.MissingExecutionRequest;
import ee.tuleva.onboarding.investment.transaction.PortfolioCostBasisService;
import ee.tuleva.onboarding.investment.transaction.RegisterCorrections;
import ee.tuleva.onboarding.investment.transaction.TransactionBatch;
import ee.tuleva.onboarding.investment.transaction.TransactionBatchRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@SharedIntegrationContext
@Transactional
class PortfolioCostBasisIT {

  private static final String FUND_ISIN = TUK75.getIsin();
  private static final String INSTRUMENT_ISIN = "IE00BFNM3G45";
  private static final String INSTRUMENT_ISIN_2 = "IE00B4L5Y983";
  private static final LocalDate BASELINE_DATE = LocalDate.of(2026, 4, 30);
  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 5, 1);
  private static final LocalDate NEXT_DATE = LocalDate.of(2026, 5, 2);

  @Autowired private PortfolioCostBasisService service;
  @Autowired private PortfolioCostBasisRepository costBasisRepository;
  @Autowired private PortfolioBaselineRepository baselineRepository;
  @Autowired private TransactionBatchRepository batchRepository;
  @Autowired private TransactionOrderRepository orderRepository;
  @Autowired private TransactionExecutionRepository executionRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private RegisterCorrections registerCorrections;

  @BeforeEach
  void clean() {
    costBasisRepository.deleteAll();
    baselineRepository.deleteAll();
  }

  @Test
  void runForFundAndDate_appliesBaselinePlusOneBuy_andProducesExpectedCostBasis() {
    seedBaseline();
    seedBuyExecution(new BigDecimal("20000.0000"), new BigDecimal("11.00000000"), "50.00");

    service.runForFundAndDate(TUK75, TRADE_DATE);

    PortfolioCostBasis row =
        costBasisRepository
            .findByFundIsinAndInstrumentIsinAndAsOfDate(FUND_ISIN, INSTRUMENT_ISIN, TRADE_DATE)
            .orElseThrow();

    assertThat(row.getQuantity()).isEqualByComparingTo("120000.0000");
    assertThat(row.getTotalCost()).isEqualByComparingTo("1220000.00");
    assertThat(row.getAvgUnitCost()).isEqualByComparingTo("10.16666667");
    assertThat(row.getDeltaQuantity()).isEqualByComparingTo("20000.0000");
    assertThat(row.getSource()).isEqualTo("DERIVED");
  }

  @Test
  void anExecutionRecordedByARegisterCorrection_entersTheCostBasisOnItsTradeDate() {
    seedBaseline();
    TransactionOrder order = persistOrder(BUY);
    order.setOrderStatus(SENT);
    orderRepository.save(order);
    entityManager.flush();
    registerCorrections.recordMissingExecution(
        order.getId(),
        new MissingExecutionRequest(
            new BigDecimal("20000"),
            new BigDecimal("11"),
            TRADE_DATE,
            TRADE_DATE.plusDays(2),
            null,
            "SEB never listed the trade",
            new CorrectionApproval(
                "proposal-1",
                new Confirmation(
                    "proposer@tuleva.ee",
                    "Proposing Operator",
                    Instant.parse("2026-05-04T08:00:00Z")),
                new Confirmation(
                    "approver@tuleva.ee",
                    "Approving Operator",
                    Instant.parse("2026-05-04T09:00:00Z")))),
        new StatedOperator("approver@tuleva.ee", "Approving Operator", "statement-1"));
    entityManager.flush();

    service.runForFundAndDate(TUK75, TRADE_DATE);

    assertThat(service.snapshotForFundAndDate(TUK75, TRADE_DATE))
        .filteredOn(snapshot -> snapshot.instrumentIsin().equals(INSTRUMENT_ISIN))
        .singleElement()
        .satisfies(
            snapshot -> {
              assertThat(snapshot.quantity()).isEqualByComparingTo("120000");
              assertThat(snapshot.totalCost()).isEqualByComparingTo("1220000.00");
            });
  }

  @Test
  void runForFundAndDate_isIdempotent_whenInvokedTwice() {
    seedBaseline();
    seedBuyExecution(new BigDecimal("20000.0000"), new BigDecimal("11.00000000"), "50.00");

    service.runForFundAndDate(TUK75, TRADE_DATE);
    service.runForFundAndDate(TUK75, TRADE_DATE);

    List<PortfolioCostBasis> rows =
        costBasisRepository.findByFundIsinAndAsOfDate(FUND_ISIN, TRADE_DATE);

    assertThat(rows).hasSize(1);
    assertThat(rows.get(0).getQuantity()).isEqualByComparingTo("120000.0000");
  }

  @Test
  void runForFundAndDate_carriesForwardPostBaselineInstrumentOnNoTradeDay() {
    seedBaseline(); // baseline holds INSTRUMENT_ISIN only
    seedBuyExecutionForIsin(
        INSTRUMENT_ISIN_2, new BigDecimal("500.0000"), new BigDecimal("20.00000000"), TRADE_DATE);

    service.runForFundAndDate(TUK75, TRADE_DATE); // buys the post-baseline instrument
    service.runForFundAndDate(TUK75, NEXT_DATE); // no execution this day

    PortfolioCostBasis nextDayRow =
        costBasisRepository
            .findByFundIsinAndInstrumentIsinAndAsOfDate(FUND_ISIN, INSTRUMENT_ISIN_2, NEXT_DATE)
            .orElseThrow();
    assertThat(nextDayRow.getQuantity()).isEqualByComparingTo("500.0000");
    assertThat(nextDayRow.getDeltaQuantity()).isEqualByComparingTo("0.0000");
  }

  @Test
  void runForFundAndDate_carriesTheTotalCostForward_insteadOfRebuildingItFromTheRoundedAverage() {
    seedBaseline();
    seedBuyExecutionForIsin(
        INSTRUMENT_ISIN_2,
        new BigDecimal("30000000.0000"),
        new BigDecimal("10.00000000"),
        TRADE_DATE);
    seedBuyExecutionForIsin(
        INSTRUMENT_ISIN_2, new BigDecimal("1.0000"), new BigDecimal("11.00000000"), TRADE_DATE);

    service.runForFundAndDate(TUK75, TRADE_DATE);
    service.runForFundAndDate(TUK75, NEXT_DATE);

    PortfolioCostBasis nextDayRow =
        costBasisRepository
            .findByFundIsinAndInstrumentIsinAndAsOfDate(FUND_ISIN, INSTRUMENT_ISIN_2, NEXT_DATE)
            .orElseThrow();
    assertThat(nextDayRow.getQuantity()).isEqualByComparingTo("30000001.0000");
    assertThat(nextDayRow.getTotalCost()).isEqualByComparingTo("300000011.00");
    assertThat(nextDayRow.getAvgUnitCost()).isEqualByComparingTo("10.00000003");
  }

  @Test
  void runForFundAndDate_repurchaseAfterASoldOutRowWithCostLeftByOlderCode_startsFromZeroCost() {
    seedBaseline();
    costBasisRepository.save(
        PortfolioCostBasis.builder()
            .fundIsin(FUND_ISIN)
            .instrumentIsin(INSTRUMENT_ISIN_2)
            .asOfDate(TRADE_DATE)
            .quantity(new BigDecimal("0.0000"))
            .avgUnitCost(new BigDecimal("0.00000000"))
            .totalCost(new BigDecimal("0.10"))
            .source("DERIVED")
            .build());
    seedBuyExecutionForIsin(
        INSTRUMENT_ISIN_2, new BigDecimal("1.0000"), new BigDecimal("12.00000000"), NEXT_DATE);

    service.runForFundAndDate(TUK75, NEXT_DATE);

    PortfolioCostBasis repurchased =
        costBasisRepository
            .findByFundIsinAndInstrumentIsinAndAsOfDate(FUND_ISIN, INSTRUMENT_ISIN_2, NEXT_DATE)
            .orElseThrow();
    assertThat(repurchased.getQuantity()).isEqualByComparingTo("1.0000");
    assertThat(repurchased.getTotalCost()).isEqualByComparingTo("12.00");
    assertThat(repurchased.getAvgUnitCost()).isEqualByComparingTo("12.00000000");
  }

  @Test
  void runForFundAndDate_rebuild_deletesRowForACorrectedAwayExecution() {
    seedBaseline(); // baseline holds INSTRUMENT_ISIN
    seedBuyExecutionForIsin(
        INSTRUMENT_ISIN_2, new BigDecimal("500.0000"), new BigDecimal("20.00000000"), TRADE_DATE);
    service.runForFundAndDate(TUK75, TRADE_DATE);
    assertThat(
            costBasisRepository.findByFundIsinAndInstrumentIsinAndAsOfDate(
                FUND_ISIN, INSTRUMENT_ISIN_2, TRADE_DATE))
        .isPresent();

    // The erroneous execution is corrected away, then the day is rebuilt (as the self-heal does)
    executionRepository.deleteAll();
    entityManager.flush();

    service.runForFundAndDate(TUK75, TRADE_DATE);

    assertThat(
            costBasisRepository.findByFundIsinAndInstrumentIsinAndAsOfDate(
                FUND_ISIN, INSTRUMENT_ISIN_2, TRADE_DATE))
        .isEmpty();
    assertThat(
            costBasisRepository.findByFundIsinAndInstrumentIsinAndAsOfDate(
                FUND_ISIN, INSTRUMENT_ISIN, TRADE_DATE))
        .isPresent();
  }

  private void seedBaseline() {
    PortfolioBaseline baseline =
        PortfolioBaseline.builder()
            .fundIsin(FUND_ISIN)
            .baselineDate(BASELINE_DATE)
            .loadedBy("test")
            .build();
    baseline.addEntry(
        PortfolioBaselineEntry.builder()
            .instrumentIsin(INSTRUMENT_ISIN)
            .quantity(new BigDecimal("100000.0000"))
            .avgUnitCost(new BigDecimal("10.00000000"))
            .build());
    baselineRepository.save(baseline);
    entityManager.flush();
  }

  private void seedBuyExecution(BigDecimal qty, BigDecimal unitPrice, String commission) {
    TransactionOrder order = persistOrder(BUY);
    TransactionExecution exec =
        TransactionExecution.builder()
            .orderId(order.getId())
            .brokerTransactionId("DLA" + UUID.randomUUID())
            .executionTimestamp(TRADE_DATE.atStartOfDay().toInstant(ZoneOffset.UTC))
            .executedQuantity(qty)
            .unitPrice(unitPrice)
            .totalConsideration(qty.multiply(unitPrice))
            .commissionAmount(new BigDecimal(commission))
            .scheduledSettlementDate(TRADE_DATE.plusDays(2))
            .source("SEB_OOTEL")
            .reportedDate(TRADE_DATE)
            .build();
    executionRepository.save(exec);
    entityManager.flush();
  }

  private TransactionOrder persistOrder(TransactionType type) {
    return persistOrder(INSTRUMENT_ISIN, type, TRADE_DATE);
  }

  private void seedBuyExecutionForIsin(
      String isin, BigDecimal qty, BigDecimal unitPrice, LocalDate date) {
    TransactionOrder order = persistOrder(isin, BUY, date);
    TransactionExecution exec =
        TransactionExecution.builder()
            .orderId(order.getId())
            .brokerTransactionId("DLA" + UUID.randomUUID())
            .executionTimestamp(date.atStartOfDay().toInstant(ZoneOffset.UTC))
            .executedQuantity(qty)
            .unitPrice(unitPrice)
            .totalConsideration(qty.multiply(unitPrice))
            .commissionAmount(BigDecimal.ZERO)
            .scheduledSettlementDate(date.plusDays(2))
            .source("SEB_OOTEL")
            .reportedDate(date)
            .build();
    executionRepository.save(exec);
    entityManager.flush();
  }

  private TransactionOrder persistOrder(String isin, TransactionType type, LocalDate date) {
    TransactionBatch batch =
        batchRepository.save(TransactionBatch.builder().fund(TUK75).createdBy("test").build());
    return orderRepository.save(
        TransactionOrder.builder()
            .batch(batch)
            .fund(TUK75)
            .instrumentIsin(isin)
            .transactionType(type)
            .instrumentType(ETF)
            .orderQuantity(new BigDecimal("20000"))
            .orderVenue(SEB)
            .orderTimestamp(date.atStartOfDay().toInstant(ZoneOffset.UTC))
            .orderUuid(UUID.randomUUID())
            .build());
  }
}
