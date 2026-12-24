package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SETTLED;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionKind.ACTUAL_SETTLEMENT_DATE;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionKind.EXPECTED_SETTLEMENT_DATE;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionKind.MISSING_EXECUTION;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionLog.REGISTER_CORRECTION_EVENT;
import static ee.tuleva.onboarding.investment.transaction.SettlementSource.BANK_STATEMENT;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.StatedOperator;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@DataJpaTest
@Import({
  RegisterCorrectionController.class,
  RegisterCorrections.class,
  RegisterCorrectionLog.class,
  SettlementDateCorrections.class,
  RegisterCorrectionRepository.class,
  RegisterCorrectionRefusalAdvice.class,
  RegisterCorrectionIT.FixedClock.class
})
class RegisterCorrectionIT {

  private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
  private static final StatedOperator APPROVER =
      new StatedOperator("approver@tuleva.ee", "Approving Operator", "statement-1");

  @TestConfiguration
  static class FixedClock {

    @Bean
    Clock clock() {
      return Clock.fixed(NOW, ZoneId.of("Europe/Tallinn"));
    }
  }

  @Autowired RegisterCorrectionController controller;
  @Autowired TransactionBatchRepository batchRepository;
  @Autowired TransactionOrderRepository orderRepository;
  @Autowired TransactionExecutionRepository executionRepository;
  @Autowired TransactionSettlementRepository settlementRepository;
  @Autowired RegisterCorrectionRepository correctionRepository;
  @Autowired TransactionAuditEventRepository auditEventRepository;
  @Autowired JdbcClient jdbcClient;
  @Autowired EntityManager entityManager;

  MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    mockMvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new RegisterCorrectionRefusalAdvice())
            .build();
  }

  @Test
  void aSentOrderWithoutAnExecution_isExecutedByTheRecordedOne_withWhoProposedAndApprovedIt()
      throws Exception {
    TransactionOrder order = order(ETF, SENT);

    recordMissingExecution(order, "proposal-1", "DLA0000001")
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.kind").value("MISSING_EXECUTION"))
        .andExpect(jsonPath("$.orderId").value(order.getId()));

    assertThat(statusOf(order)).isEqualTo(EXECUTED);
    TransactionExecution execution = executionRepository.findAllByOrderId(order.getId()).getFirst();
    assertThat(execution)
        .extracting(
            TransactionExecution::getAggregatedOrderId,
            TransactionExecution::getBrokerTransactionId,
            TransactionExecution::getExecutionTimestamp,
            TransactionExecution::getExecutedQuantity,
            TransactionExecution::getUnitPrice,
            TransactionExecution::getTotalConsideration,
            TransactionExecution::getSettlementAmount,
            TransactionExecution::getScheduledSettlementDate,
            TransactionExecution::getReportedDate,
            TransactionExecution::getNavDate,
            TransactionExecution::getSource,
            TransactionExecution::getModifiedBy)
        .containsExactly(
            order.getOrderUuid(),
            "DLA0000001",
            Instant.parse("2026-03-09T22:00:00Z"),
            new BigDecimal("16922.0000"),
            new BigDecimal("10.12800000"),
            new BigDecimal("171386.02"),
            new BigDecimal("171386.02"),
            LocalDate.of(2026, 3, 12),
            LocalDate.of(2026, 3, 10),
            LocalDate.of(2026, 3, 10),
            "REGISTER_CORRECTION",
            "approver@tuleva.ee");
    assertThat(correctionRepository.findByOrderId(order.getId()))
        .extracting(
            RegisterCorrection::correctionKind,
            RegisterCorrection::executionId,
            RegisterCorrection::reason,
            RegisterCorrection::proposedBy,
            RegisterCorrection::proposedByName,
            RegisterCorrection::proposedAt,
            RegisterCorrection::approvedBy,
            RegisterCorrection::approvedAt,
            RegisterCorrection::dashboardProposalId,
            RegisterCorrection::operatorStatementId,
            RegisterCorrection::createdAt)
        .containsExactly(
            tuple(
                MISSING_EXECUTION,
                execution.getId(),
                "SEB listed the trade without our reference",
                "proposer@tuleva.ee",
                "Proposing Operator",
                Instant.parse("2026-12-05T08:00:00Z"),
                "approver@tuleva.ee",
                Instant.parse("2026-12-05T09:00:00Z"),
                "proposal-1",
                "statement-1",
                NOW));
    assertThat(
            auditEventRepository.findByOrderIdAndEventType(
                order.getId(), REGISTER_CORRECTION_EVENT))
        .singleElement()
        .satisfies(
            event ->
                assertThat(event.getPayload())
                    .containsEntry("kind", "MISSING_EXECUTION")
                    .containsEntry("reason", "SEB listed the trade without our reference")
                    .containsEntry("executedQuantity", "16922"));
  }

  @Test
  void aFundOrdersRecordedExecution_leavesItsNavDateToSebsConfirmation() throws Exception {
    TransactionOrder order = order(FUND, SENT);

    recordMissingExecution(order, "proposal-1", null).andExpect(status().isCreated());

    TransactionExecution execution = executionRepository.findAllByOrderId(order.getId()).getFirst();
    assertThat(execution.getNavDate()).isNull();
    assertThat(execution.getBrokerTransactionId()).isNull();
  }

  @Test
  void anOrderThatAlreadyHasAnExecution_isRefusedAndNothingIsWritten() throws Exception {
    TransactionOrder order = order(ETF, SENT);
    execution(order, "DLA0000009", LocalDate.of(2026, 3, 12));

    recordMissingExecution(order, "proposal-1", "DLA0000001")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.refusal").value("ORDER_ALREADY_HAS_AN_EXECUTION"));

    assertThat(executionRepository.findAllByOrderId(order.getId())).hasSize(1);
    assertThat(correctionRepository.findByOrderId(order.getId())).isEmpty();
  }

  @Test
  void anOrderThatIsNotSent_isRefused() throws Exception {
    TransactionOrder order = order(ETF, OrderStatus.CANCELLED);

    recordMissingExecution(order, "proposal-1", "DLA0000001")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.refusal").value("ORDER_NOT_SENT"));
  }

  @Test
  void aBrokerReferenceAlreadyOnAnotherOrdersExecution_isRefused() throws Exception {
    execution(order(ETF, EXECUTED), "DLA0000001", LocalDate.of(2026, 3, 12));
    TransactionOrder order = order(ETF, SENT);

    recordMissingExecution(order, "proposal-1", "DLA0000001")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.refusal").value("BROKER_REFERENCE_IN_USE"));

    assertThat(statusOf(order)).isEqualTo(SENT);
  }

  @Test
  void aCorrectionWithoutAnOperatorStatement_isRefused() throws Exception {
    TransactionOrder order = order(ETF, SENT);

    mockMvc
        .perform(
            post("/admin/transaction-orders/{id}/missing-execution", order.getId())
                .header("X-Admin-Token", "any-token")
                .contentType(APPLICATION_JSON)
                .content(missingExecution("proposal-1", "proposer@tuleva.ee", null)))
        .andExpect(status().isUnauthorized());

    assertThat(statusOf(order)).isEqualTo(SENT);
  }

  @Test
  void aCorrectionTheProposerApprovedThemselves_isRefused() throws Exception {
    TransactionOrder order = order(ETF, SENT);

    perform(
            "/admin/transaction-orders/{id}/missing-execution",
            order.getId(),
            missingExecution("proposal-1", "APPROVER@tuleva.ee", null))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.refusal").value("PROPOSED_AND_APPROVED_BY_ONE_PERSON"));
  }

  @Test
  void anApprovalThatIsNotTheStatedPersons_isRefused() throws Exception {
    TransactionOrder order = order(ETF, SENT);

    mockMvc
        .perform(
            post("/admin/transaction-orders/{id}/missing-execution", order.getId())
                .requestAttr(
                    StatedOperator.ATTRIBUTE,
                    new StatedOperator("someone@tuleva.ee", "Someone Else", "statement-2"))
                .contentType(APPLICATION_JSON)
                .content(missingExecution("proposal-1", "proposer@tuleva.ee", null)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.refusal").value("NOT_APPROVED_BY_THE_STATED_OPERATOR"));
  }

  @Test
  void aProposalAppliedOnce_isRefusedTheSecondTime() throws Exception {
    TransactionOrder first = order(FUND, SENT);
    TransactionOrder second = order(FUND, SENT);
    recordMissingExecution(first, "proposal-1", null).andExpect(status().isCreated());

    recordMissingExecution(second, "proposal-1", null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.refusal").value("PROPOSAL_ALREADY_APPLIED"));

    assertThat(statusOf(second)).isEqualTo(SENT);
  }

  @Test
  void anExpectedSettlementDateCorrection_isItsOwnRowAndTheLatestOneIsWhatReadersSee()
      throws Exception {
    TransactionOrder order = order(FUND, EXECUTED);
    TransactionExecution execution = execution(order, "DLA0000001", LocalDate.of(2026, 3, 12));
    settled(order, LocalDate.of(2026, 3, 16));

    correctExpectedDate(execution, "proposal-1", "2026-03-12", "2026-03-13")
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.previousDate").value("2026-03-12"))
        .andExpect(jsonPath("$.correctedDate").value("2026-03-13"));
    correctExpectedDate(execution, "proposal-2", "2026-03-13", "2026-03-16")
        .andExpect(status().isCreated());

    assertThat(executionRepository.findById(execution.getId()).orElseThrow())
        .extracting(TransactionExecution::getScheduledSettlementDate)
        .isEqualTo(LocalDate.of(2026, 3, 12));
    assertThat(correctionRepository.findByOrderId(order.getId()))
        .extracting(
            RegisterCorrection::correctionKind,
            RegisterCorrection::previousDate,
            RegisterCorrection::correctedDate)
        .containsExactly(
            tuple(EXPECTED_SETTLEMENT_DATE, LocalDate.of(2026, 3, 12), LocalDate.of(2026, 3, 13)),
            tuple(EXPECTED_SETTLEMENT_DATE, LocalDate.of(2026, 3, 13), LocalDate.of(2026, 3, 16)));
    assertThat(settlementDelayOf(order))
        .containsEntry("benchmark_settlement_date", LocalDate.of(2026, 3, 16))
        .containsEntry("settled_on_time", true);
  }

  @Test
  void anExpectedDateCorrectionFromADateNoLongerCurrent_isRefused() throws Exception {
    TransactionOrder order = order(FUND, EXECUTED);
    TransactionExecution execution = execution(order, "DLA0000001", LocalDate.of(2026, 3, 12));
    correctExpectedDate(execution, "proposal-1", "2026-03-12", "2026-03-13")
        .andExpect(status().isCreated());

    correctExpectedDate(execution, "proposal-2", "2026-03-12", "2026-03-16")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.refusal").value("DATE_CHANGED_SINCE_PROPOSED"));
  }

  @Test
  void anActualSettlementDateCorrection_isItsOwnRowAndTheSettlementIsJudgedByIt() throws Exception {
    TransactionOrder order = order(FUND, EXECUTED);
    execution(order, "DLA0000001", LocalDate.of(2026, 3, 12));
    settled(order, LocalDate.of(2026, 3, 12));

    perform(
            "/admin/transaction-orders/{id}/actual-settlement-date",
            order.getId(),
            dateCorrection("proposal-1", "2026-03-12", "2026-03-17"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.kind").value("ACTUAL_SETTLEMENT_DATE"))
        .andExpect(jsonPath("$.executionId").doesNotExist());

    assertThat(settlementRepository.findByOrderId(order.getId()).orElseThrow().getReportDate())
        .isEqualTo(LocalDate.of(2026, 3, 12));
    assertThat(correctionRepository.findByOrderId(order.getId()))
        .extracting(RegisterCorrection::correctionKind, RegisterCorrection::correctedDate)
        .containsExactly(tuple(ACTUAL_SETTLEMENT_DATE, LocalDate.of(2026, 3, 17)));
    assertThat(settlementDelayOf(order))
        .containsEntry("actual_settlement_date", LocalDate.of(2026, 3, 17))
        .containsEntry("settled_on_time", false);
  }

  @Test
  void theLatestSettlementDateCorrection_winsOverDatesSebAndTheBankReportAfterIt()
      throws Exception {
    TransactionOrder order = order(FUND, EXECUTED);
    TransactionExecution execution = execution(order, "DLA0000001", LocalDate.of(2026, 3, 12));
    settled(order, LocalDate.of(2026, 3, 16));
    correctExpectedDate(execution, "proposal-1", "2026-03-12", "2026-03-13")
        .andExpect(status().isCreated());
    perform(
            "/admin/transaction-orders/{id}/actual-settlement-date",
            order.getId(),
            dateCorrection("proposal-2", "2026-03-16", "2026-03-17"))
        .andExpect(status().isCreated());

    TransactionExecution relistedBySeb =
        executionRepository.findById(execution.getId()).orElseThrow();
    relistedBySeb.setScheduledSettlementDate(LocalDate.of(2026, 3, 11));
    executionRepository.save(relistedBySeb);
    TransactionSettlement redatedByTheBank =
        settlementRepository.findByOrderId(order.getId()).orElseThrow();
    redatedByTheBank.setReportDate(LocalDate.of(2026, 3, 18));
    settlementRepository.save(redatedByTheBank);
    entityManager.flush();

    assertThat(settlementDelayOf(order))
        .containsEntry("benchmark_settlement_date", LocalDate.of(2026, 3, 13))
        .containsEntry("actual_settlement_date", LocalDate.of(2026, 3, 17))
        .containsEntry("settled_on_time", false);
  }

  @Test
  void anActualSettlementDateCorrectionOfAnUnsettledOrder_isRefused() throws Exception {
    TransactionOrder order = order(FUND, EXECUTED);

    perform(
            "/admin/transaction-orders/{id}/actual-settlement-date",
            order.getId(),
            dateCorrection("proposal-1", "2026-03-12", "2026-03-17"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.refusal").value("ORDER_NOT_SETTLED"));
  }

  private ResultActions recordMissingExecution(
      TransactionOrder order, String proposalId, String brokerReference) throws Exception {
    return perform(
        "/admin/transaction-orders/{id}/missing-execution",
        order.getId(),
        missingExecution(proposalId, "proposer@tuleva.ee", brokerReference));
  }

  private ResultActions correctExpectedDate(
      TransactionExecution execution, String proposalId, String from, String to) throws Exception {
    return perform(
        "/admin/transaction-executions/{id}/expected-settlement-date",
        execution.getId(),
        dateCorrection(proposalId, from, to));
  }

  private ResultActions perform(String path, long id, String body) throws Exception {
    ResultActions result =
        mockMvc.perform(
            post(path, id)
                .requestAttr(StatedOperator.ATTRIBUTE, APPROVER)
                .contentType(APPLICATION_JSON)
                .content(body));
    entityManager.flush();
    entityManager.clear();
    return result;
  }

  private static String missingExecution(
      String proposalId, String proposer, String brokerReference) {
    return """
        {"quantity": 16922, "unitPrice": 10.128, "tradeDate": "2026-03-10",
         "settlementDate": "2026-03-12", "brokerReference": %s,
         "reason": "SEB listed the trade without our reference",
         "approval": %s}
        """
        .formatted(
            brokerReference == null ? "null" : "\"" + brokerReference + "\"",
            approval(proposalId, proposer));
  }

  private static String dateCorrection(String proposalId, String from, String to) {
    return """
        {"from": "%s", "to": "%s", "reason": "The bank booked it later", "approval": %s}
        """
        .formatted(from, to, approval(proposalId, "proposer@tuleva.ee"));
  }

  private static String approval(String proposalId, String proposer) {
    return """
        {"proposalId": "%s",
         "proposedBy": {"email": "%s", "name": "Proposing Operator", "at": "2026-12-05T08:00:00Z"},
         "approvedBy": {"email": "approver@tuleva.ee", "name": "Approving Operator",
                        "at": "2026-12-05T09:00:00Z"}}
        """
        .formatted(proposalId, proposer);
  }

  private OrderStatus statusOf(TransactionOrder order) {
    return orderRepository.findById(order.getId()).orElseThrow().getOrderStatus();
  }

  private Map<String, Object> settlementDelayOf(TransactionOrder order) {
    return jdbcClient
        .sql(
            "SELECT benchmark_settlement_date, actual_settlement_date, settled_on_time"
                + " FROM v_settlement_delays WHERE order_id = :id")
        .param("id", order.getId())
        .query(
            (rs, row) ->
                Map.<String, Object>of(
                    "benchmark_settlement_date",
                    rs.getObject("benchmark_settlement_date", LocalDate.class),
                    "actual_settlement_date",
                    rs.getObject("actual_settlement_date", LocalDate.class),
                    "settled_on_time",
                    rs.getBoolean("settled_on_time")))
        .single();
  }

  private TransactionOrder order(InstrumentType instrumentType, OrderStatus status) {
    TransactionBatch batch =
        batchRepository.save(TransactionBatch.builder().fund(TUK75).createdBy("test").build());
    TransactionOrder order =
        orderRepository.save(
            TransactionOrder.builder()
                .batch(batch)
                .fund(TUK75)
                .instrumentIsin("IE00BFNM3D14")
                .transactionType(BUY)
                .instrumentType(instrumentType)
                .orderQuantity(new BigDecimal("16922"))
                .orderVenue(OrderVenue.SEB)
                .orderUuid(UUID.randomUUID())
                .orderStatus(status)
                .orderTimestamp(Instant.parse("2026-03-10T08:00:00Z"))
                .expectedSettlementDate(LocalDate.of(2026, 3, 12))
                .build());
    entityManager.flush();
    return order;
  }

  private TransactionExecution execution(
      TransactionOrder order, String brokerReference, LocalDate scheduledSettlementDate) {
    TransactionExecution execution =
        executionRepository.save(
            TransactionExecution.builder()
                .orderId(order.getId())
                .brokerTransactionId(brokerReference)
                .executionTimestamp(Instant.parse("2026-03-10T09:00:00Z"))
                .executedQuantity(new BigDecimal("16922"))
                .scheduledSettlementDate(scheduledSettlementDate)
                .source("SEB_OOTEL")
                .build());
    entityManager.flush();
    return execution;
  }

  private void settled(TransactionOrder order, LocalDate reportDate) {
    settlementRepository.save(
        TransactionSettlement.builder()
            .orderId(order.getId())
            .settledAt(NOW)
            .reportDate(reportDate)
            .source(BANK_STATEMENT)
            .build());
    order.setOrderStatus(SETTLED);
    orderRepository.save(order);
    entityManager.flush();
  }
}
