package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresh;
import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresher;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import(RefreshedRegisterPreparation.class)
class RefreshedRegisterPreparationIT {

  @MockitoBean CostBasisRefresher costBasisRefresher;
  @MockitoBean TransactionPreparationService preparationService;

  @Autowired RefreshedRegisterPreparation preparation;
  @Autowired TransactionBatchRepository batchRepository;
  @Autowired TransactionOrderRepository orderRepository;
  @Autowired TransactionExecutionRepository executionRepository;
  @Autowired EntityManager entityManager;
  @Autowired JdbcClient jdbcClient;

  @Test
  void theCalculationReadsAFillCorrectedAfterTheRebuildLoadedItInTheSameRequest() {
    List<Long> orderIds = List.of(orderFilledWith("500").getId());
    given(costBasisRefresher.refresh(TUV100))
        .willAnswer(
            invocation -> {
              executionRepository.findByOrderIdIn(orderIds);
              correctTheFillInTheDatabaseTo("800");
              return CostBasisRefresh.refreshed();
            });
    given(preparationService.processCommand(any(), any()))
        .willAnswer(
            invocation -> {
              assertThat(executionRepository.findByOrderIdIn(orderIds))
                  .singleElement()
                  .extracting(TransactionExecution::getExecutedQuantity)
                  .isEqualTo(new BigDecimal("800.0000"));
              return new CommandOutcome.Failed();
            });

    CommandOutcome outcome =
        preparation.process(
            TransactionCommand.builder().fund(TUV100).asOfDate(LocalDate.of(2026, 12, 30)).build());

    assertThat(outcome).isEqualTo(new CommandOutcome.Failed());
  }

  private void correctTheFillInTheDatabaseTo(String quantity) {
    jdbcClient
        .sql("UPDATE investment_transaction_execution SET executed_quantity = :quantity")
        .param("quantity", new BigDecimal(quantity))
        .update();
  }

  private TransactionOrder orderFilledWith(String quantity) {
    TransactionBatch batch =
        batchRepository.save(
            TransactionBatch.builder().fund(TUV100).createdBy("test").metadata(Map.of()).build());
    TransactionOrder order =
        orderRepository.save(
            TransactionOrder.builder()
                .batch(batch)
                .fund(TUV100)
                .instrumentIsin("IE00BFG1TM61")
                .transactionType(BUY)
                .instrumentType(ETF)
                .orderVenue(SEB)
                .build());
    executionRepository.save(
        TransactionExecution.builder()
            .orderId(order.getId())
            .executionTimestamp(Instant.parse("2026-12-29T10:00:00Z"))
            .executedQuantity(new BigDecimal(quantity))
            .source("SEB_OOTEL")
            .build());
    entityManager.flush();
    entityManager.clear();
    return order;
  }
}
