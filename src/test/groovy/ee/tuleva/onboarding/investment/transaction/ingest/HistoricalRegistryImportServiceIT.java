package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.config.SharedIntegrationContext;
import ee.tuleva.onboarding.investment.transaction.BatchStatus;
import ee.tuleva.onboarding.investment.transaction.HistoricalImportResult;
import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.OrderStatus;
import ee.tuleva.onboarding.investment.transaction.OrderVenue;
import ee.tuleva.onboarding.investment.transaction.TransactionAuditEventRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionBatch;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionSettlement;
import ee.tuleva.onboarding.investment.transaction.TransactionSettlementRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@SharedIntegrationContext
@Transactional
class HistoricalRegistryImportServiceIT {

  private static final String SETTLED_ORDER_UUID = "0f8fad5b-d9cb-469f-a165-70867728950e";

  private static final String FULL_CSV =
      """
      order_id,fund_isin,instrument_isin,transaction_id,transaction_type,instrument_type,order_amount,order_quantity,order_timestamp,order_status,expected_settlement_date,actual_settlement_date,execution_timestamp,executed_quantity,unit_price,total_consideration,net_settlement_amount,commission_amount,comment
      0f8fad5b-d9cb-469f-a165-70867728950e,EE3600109435,IE00BFG1TM61,BR-1001,BUY,ETF,25000.00,250.000000,2025-03-10 09:00:00,SETTLED,2025-03-12,2025-03-12,2025-03-10 14:30:00,250.000000,100.10,25025.00,25030.00,5.00,initial buy
      GAS-2024-001,EE3600109435,IE0009FT4LX4,BR-1002,SELL,ETF,10000.00,100.000000,2025-04-01 09:00:00,EXECUTED,2025-04-03,,2025-04-01 15:00:00,100.000000,99.50,9950.00,9945.00,5.00,
      GAS-2024-002,EE3600109443,LU0826455353,,BUY,FUND,5000.00,,2025-05-05 09:00:00,SENT,2025-05-09,,,,,,,,pending fund buy
      """;

  @Autowired private HistoricalRegistryImportService importService;
  @Autowired private TransactionOrderRepository orderRepository;
  @Autowired private TransactionExecutionRepository executionRepository;
  @Autowired private TransactionSettlementRepository settlementRepository;
  @Autowired private TransactionAuditEventRepository auditEventRepository;
  @Autowired private SebFundConfirmationRecorder confirmationRecorder;

  @Test
  void importCreatesOrdersExecutionsAndSettlements() {
    HistoricalImportResult result = importService.importCsv(FULL_CSV);

    assertThat(result.rowCount()).isEqualTo(3);
    assertThat(result.ordersCreated()).isEqualTo(3);
    assertThat(result.executionsCreated()).isEqualTo(2);
    assertThat(result.settlementsCreated()).isEqualTo(1);
    assertThat(result.skippedExisting()).isZero();
    assertThat(result.errors()).isEmpty();
    assertThat(result.totalAmountByFund().get(TUK75)).isEqualByComparingTo("34975.00");
    assertThat(result.totalAmountByFund().get(TUK00)).isEqualByComparingTo("5000.00");

    TransactionOrder settledOrder =
        orderRepository.findByOrderUuid(UUID.fromString(SETTLED_ORDER_UUID)).orElseThrow();
    assertThat(settledOrder.getFund()).isEqualTo(TUK75);
    assertThat(settledOrder.getInstrumentIsin()).isEqualTo("IE00BFG1TM61");
    assertThat(settledOrder.getTransactionType()).isEqualTo(TransactionType.BUY);
    assertThat(settledOrder.getInstrumentType()).isEqualTo(InstrumentType.ETF);
    assertThat(settledOrder.getOrderAmount()).isEqualByComparingTo("25000.00");
    assertThat(settledOrder.getOrderQuantity()).isEqualByComparingTo("250.000000");
    assertThat(settledOrder.getOrderVenue()).isEqualTo(OrderVenue.SEB);
    assertThat(settledOrder.getOrderStatus()).isEqualTo(OrderStatus.SETTLED);
    assertThat(settledOrder.getOrderTimestamp()).isEqualTo(Instant.parse("2025-03-10T09:00:00Z"));
    assertThat(settledOrder.getExpectedSettlementDate()).isEqualTo(LocalDate.parse("2025-03-12"));
    assertThat(settledOrder.getComment()).isEqualTo("initial buy");

    TransactionBatch batch = settledOrder.getBatch();
    assertThat(batch.getFund()).isEqualTo(TUK75);
    assertThat(batch.getCreatedBy()).isEqualTo("historical-import");
    assertThat(batch.getStatus()).isEqualTo(BatchStatus.SENT);
    assertThat(batch.getMetadata()).containsEntry("source", "HISTORICAL_IMPORT");

    TransactionExecution execution =
        executionRepository.findAllByOrderId(settledOrder.getId()).getFirst();
    assertThat(execution.getBrokerTransactionId()).isEqualTo("BR-1001");
    assertThat(execution.getExecutionTimestamp()).isEqualTo(Instant.parse("2025-03-10T14:30:00Z"));
    assertThat(execution.getExecutedQuantity()).isEqualByComparingTo("250.000000");
    assertThat(execution.getUnitPrice()).isEqualByComparingTo("100.10");
    assertThat(execution.getTotalConsideration()).isEqualByComparingTo("25025.00");
    assertThat(execution.getSettlementAmount()).isEqualByComparingTo("25030.00");
    assertThat(execution.getCommissionAmount()).isEqualByComparingTo("5.00");
    assertThat(execution.getScheduledSettlementDate()).isEqualTo(LocalDate.parse("2025-03-12"));
    assertThat(execution.getSource()).isEqualTo("HISTORICAL_IMPORT");
    assertThat(execution.getModifiedBy()).isEqualTo("historical-import");

    TransactionSettlement settlement =
        settlementRepository.findByOrderId(settledOrder.getId()).orElseThrow();
    assertThat(settlement.getReportDate()).isEqualTo(LocalDate.parse("2025-03-12"));

    TransactionOrder executedOrder = findByComment("BR-1002");
    assertThat(executedOrder.getOrderStatus()).isEqualTo(OrderStatus.EXECUTED);
    assertThat(settlementRepository.findByOrderId(executedOrder.getId())).isEmpty();

    TransactionOrder sentOrder = orderRepository.findByInstrumentIsin("LU0826455353").getFirst();
    assertThat(sentOrder.getOrderStatus()).isEqualTo(OrderStatus.SENT);
    assertThat(sentOrder.getOrderQuantity()).isNull();
    assertThat(executionRepository.findAllByOrderId(sentOrder.getId())).isEmpty();
    assertThat(sentOrder.getBatch().getId()).isNotEqualTo(batch.getId());
  }

  @Test
  void importGivesAFundTradeThePricingDateOfTheSebConfirmationRecordedBeforeItAndSetsItOnce() {
    LocalDate pricingDate = LocalDate.of(2025, 5, 6);
    confirmationRecorder.record(
        new SebFundConfirmationUpload(
            "seb-confirmations/DLA0000009-001.pdf",
            Instant.parse("2025-05-06T16:00:00Z"),
            new SebFundConfirmation(
                TUK75,
                "DLA0000009",
                Instant.parse("2025-05-05T08:00:00Z"),
                pricingDate,
                LocalDate.of(2025, 5, 9),
                "LU0826455353",
                TransactionType.BUY,
                new BigDecimal("400.00"),
                new BigDecimal("12.5"),
                new BigDecimal("5000.00"),
                new BigDecimal("0.00"),
                new BigDecimal("5000.00"))));
    String csv =
        """
        order_id,fund_isin,instrument_isin,transaction_id,transaction_type,instrument_type,order_amount,order_quantity,order_timestamp,order_status,expected_settlement_date,actual_settlement_date,execution_timestamp,executed_quantity,unit_price,total_consideration,net_settlement_amount,commission_amount,comment
        GAS-2025-009,EE3600109435,LU0826455353,DLA0000009,BUY,FUND,5000.00,,2025-05-05 09:00:00,EXECUTED,2025-05-09,,2025-05-06 14:00:00,400.000000,12.50,5000.00,5000.00,,fund buy
        """;

    importService.importCsv(csv);
    importService.importCsv(csv);

    TransactionExecution execution =
        executionRepository.findByBrokerTransactionId("DLA0000009").orElseThrow();
    assertThat(execution.getNavDate()).isEqualTo(pricingDate);
    assertThat(
            auditEventRepository.findByEventTypeAndDedupKey(
                "SEB_FUND_CONFIRMATION_NAV_DATE_SET", "DLA0000009"))
        .singleElement()
        .satisfies(
            event ->
                assertThat(event.getPayload())
                    .containsEntry("executionId", String.valueOf(execution.getId()))
                    .containsEntry("navDate", "2025-05-06")
                    .doesNotContainKey("previousNavDate"));
  }

  @Test
  void importIsIdempotentAcrossReRuns() {
    importService.importCsv(FULL_CSV);
    long ordersAfterFirst = orderRepository.count();
    long executionsAfterFirst = executionRepository.count();
    long settlementsAfterFirst = settlementRepository.count();

    HistoricalImportResult second = importService.importCsv(FULL_CSV);

    assertThat(second.rowCount()).isEqualTo(3);
    assertThat(second.skippedExisting()).isEqualTo(3);
    assertThat(second.ordersCreated()).isZero();
    assertThat(second.executionsCreated()).isZero();
    assertThat(second.settlementsCreated()).isZero();
    assertThat(second.errors()).isEmpty();
    assertThat(orderRepository.count()).isEqualTo(ordersAfterFirst);
    assertThat(executionRepository.count()).isEqualTo(executionsAfterFirst);
    assertThat(settlementRepository.count()).isEqualTo(settlementsAfterFirst);
  }

  @Test
  void importWithInvalidRowPersistsNothing() {
    long ordersBefore = orderRepository.count();
    String csv =
        """
        order_id,fund_isin,instrument_isin,transaction_id,transaction_type,instrument_type,order_amount,order_quantity,order_timestamp,order_status,expected_settlement_date,actual_settlement_date,execution_timestamp,executed_quantity,unit_price,total_consideration,net_settlement_amount,commission_amount,comment
        GAS-2024-010,EE3600109435,IE00BFG1TM61,,BUY,ETF,1000.00,,2025-03-10 09:00:00,SENT,2025-03-12,,,,,,,,
        GAS-2024-011,XX0000000000,IE00BFG1TM61,,BUY,ETF,1000.00,,2025-03-10 09:00:00,SENT,2025-03-12,,,,,,,,
        """;

    HistoricalImportResult result = importService.importCsv(csv);

    assertThat(result.rowCount()).isEqualTo(2);
    assertThat(result.ordersCreated()).isZero();
    assertThat(result.errors())
        .containsExactly(
            new HistoricalImportResult.RowError(3, "Unknown fund: fundIsin=XX0000000000"));
    assertThat(orderRepository.count()).isEqualTo(ordersBefore);
  }

  @Test
  void importWithInFileDuplicateBrokerTransactionIdPersistsNothing() {
    long ordersBefore = orderRepository.count();
    String csv =
        """
        order_id,fund_isin,instrument_isin,transaction_id,transaction_type,instrument_type,order_amount,order_quantity,order_timestamp,order_status,expected_settlement_date,actual_settlement_date,execution_timestamp,executed_quantity,unit_price,total_consideration,net_settlement_amount,commission_amount,comment
        GAS-2024-040,EE3600109435,IE00BFG1TM61,BR-3040,BUY,ETF,1000.00,10.000000,2025-03-10 09:00:00,EXECUTED,2025-03-12,,2025-03-10 14:30:00,10.000000,100.00,1000.00,995.00,5.00,
        GAS-2024-041,EE3600109435,IE00BFG1TM61,BR-3040,BUY,ETF,2000.00,20.000000,2025-03-11 09:00:00,EXECUTED,2025-03-13,,2025-03-11 14:30:00,20.000000,100.00,2000.00,1995.00,5.00,
        """;

    HistoricalImportResult result = importService.importCsv(csv);

    assertThat(result.rowCount()).isEqualTo(2);
    assertThat(result.ordersCreated()).isZero();
    assertThat(result.executionsCreated()).isZero();
    assertThat(result.errors())
        .containsExactly(
            new HistoricalImportResult.RowError(
                3, "Duplicate brokerTransactionId in file: brokerTransactionId=BR-3040"));
    assertThat(orderRepository.count()).isEqualTo(ordersBefore);
    assertThat(executionRepository.findByBrokerTransactionId("BR-3040")).isEmpty();
  }

  @Test
  void importWithAlreadyPersistedDuplicateBrokerTransactionIdReportsRowError() {
    importService.importCsv(
        """
        order_id,fund_isin,instrument_isin,transaction_id,transaction_type,instrument_type,order_amount,order_quantity,order_timestamp,order_status,expected_settlement_date,actual_settlement_date,execution_timestamp,executed_quantity,unit_price,total_consideration,net_settlement_amount,commission_amount,comment
        GAS-2024-060,EE3600109435,IE00BFG1TM61,BR-3060,BUY,ETF,1000.00,10.000000,2025-03-10 09:00:00,EXECUTED,2025-03-12,,2025-03-10 14:30:00,10.000000,100.00,1000.00,995.00,5.00,
        """);
    long ordersBefore = orderRepository.count();
    String csv =
        """
        order_id,fund_isin,instrument_isin,transaction_id,transaction_type,instrument_type,order_amount,order_quantity,order_timestamp,order_status,expected_settlement_date,actual_settlement_date,execution_timestamp,executed_quantity,unit_price,total_consideration,net_settlement_amount,commission_amount,comment
        GAS-2024-061,EE3600109435,IE00BFG1TM61,BR-3060,BUY,ETF,2000.00,20.000000,2025-03-11 09:00:00,EXECUTED,2025-03-13,,2025-03-11 14:30:00,20.000000,100.00,2000.00,1995.00,5.00,
        """;

    HistoricalImportResult result = importService.importCsv(csv);

    assertThat(result.rowCount()).isEqualTo(1);
    assertThat(result.ordersCreated()).isZero();
    assertThat(result.errors())
        .containsExactly(
            new HistoricalImportResult.RowError(
                2, "Duplicate brokerTransactionId: brokerTransactionId=BR-3060"));
    assertThat(orderRepository.count()).isEqualTo(ordersBefore);
  }

  @Test
  void reportedDateComesFromTheTradeDate() {
    importService.importCsv(FULL_CSV);

    TransactionExecution execution =
        executionRepository.findByBrokerTransactionId("BR-1001").orElseThrow();

    assertThat(execution.getReportedDate()).isEqualTo(LocalDate.of(2025, 3, 10));
  }

  @Test
  void anEtfFillGetsItsTradeDateAsItsNavDate() {
    importService.importCsv(FULL_CSV);

    TransactionExecution execution =
        executionRepository.findByBrokerTransactionId("BR-1001").orElseThrow();

    assertThat(execution.getNavDate()).isEqualTo(LocalDate.of(2025, 3, 10));
  }

  @Test
  void aMutualFundFillLeavesItsNavDateToItsSebConfirmation() {
    String csv =
        """
        order_id,fund_isin,instrument_isin,transaction_id,transaction_type,instrument_type,order_amount,order_quantity,order_timestamp,order_status,expected_settlement_date,actual_settlement_date,execution_timestamp,executed_quantity,unit_price,total_consideration,net_settlement_amount,commission_amount,comment
        GAS-9204,EE3600109443,LU0826455353,BR-9204,BUY,FUND,5000.00,,2025-05-05 09:00:00,EXECUTED,2025-05-09,,2025-05-05 14:30:00,4000.000000,1.25,5000.00,5000.00,,
        """;

    HistoricalImportResult result = importService.importCsv(csv);

    assertThat(result.errors()).isEmpty();
    TransactionExecution execution =
        executionRepository.findByBrokerTransactionId("BR-9204").orElseThrow();
    assertThat(execution.getNavDate()).isNull();
  }

  @Test
  void reportedDateFallsBackToTheOrderTimestampWhenThereIsNoTradeDate() {
    String csv =
        """
        order_id,fund_isin,instrument_isin,transaction_id,transaction_type,instrument_type,order_amount,order_quantity,order_timestamp,order_status,expected_settlement_date,actual_settlement_date,execution_timestamp,executed_quantity,unit_price,total_consideration,net_settlement_amount,commission_amount,comment
        GAS-9201,EE3600109435,IE00BFG1TM61,BR-9201,BUY,ETF,25000.00,250.000000,2025-03-10 09:00:00,EXECUTED,2025-03-12,,,250.000000,100.10,25025.00,25030.00,5.00,
        """;

    HistoricalImportResult result = importService.importCsv(csv);

    assertThat(result.errors()).isEmpty();
    TransactionExecution execution =
        executionRepository.findByBrokerTransactionId("BR-9201").orElseThrow();
    assertThat(execution.getReportedDate()).isEqualTo(LocalDate.of(2025, 3, 10));
  }

  @Test
  void reportedDateFallsBackToTheSettlementDateWhenThereIsNoTimestampAtAll() {
    String csv =
        """
        order_id,fund_isin,instrument_isin,transaction_id,transaction_type,instrument_type,order_amount,order_quantity,order_timestamp,order_status,expected_settlement_date,actual_settlement_date,execution_timestamp,executed_quantity,unit_price,total_consideration,net_settlement_amount,commission_amount,comment
        GAS-9202,EE3600109435,IE00BFG1TM61,BR-9202,BUY,ETF,25000.00,250.000000,,SENT,2025-03-12,2025-03-14,,250.000000,100.10,25025.00,25030.00,5.00,
        """;

    HistoricalImportResult result = importService.importCsv(csv);

    assertThat(result.errors()).isEmpty();
    TransactionExecution execution =
        executionRepository.findByBrokerTransactionId("BR-9202").orElseThrow();
    assertThat(execution.getReportedDate()).isEqualTo(LocalDate.of(2025, 3, 14));
  }

  @Test
  void reportedDateIsLeftUnsetWhenTheRowCarriesNoDateAtAll() {
    String csv =
        """
        order_id,fund_isin,instrument_isin,transaction_id,transaction_type,instrument_type,order_amount,order_quantity,order_timestamp,order_status,expected_settlement_date,actual_settlement_date,execution_timestamp,executed_quantity,unit_price,total_consideration,net_settlement_amount,commission_amount,comment
        GAS-9203,EE3600109435,IE00BFG1TM61,BR-9203,BUY,ETF,25000.00,250.000000,,SENT,,,,250.000000,100.10,25025.00,25030.00,5.00,
        """;

    HistoricalImportResult result = importService.importCsv(csv);

    assertThat(result.errors()).isEmpty();
    TransactionExecution execution =
        executionRepository.findByBrokerTransactionId("BR-9203").orElseThrow();
    assertThat(execution.getReportedDate()).isNull();
  }

  private TransactionOrder findByComment(String brokerTransactionId) {
    TransactionExecution execution =
        executionRepository.findByBrokerTransactionId(brokerTransactionId).orElseThrow();
    return orderRepository.findById(execution.getOrderId()).orElseThrow();
  }
}
