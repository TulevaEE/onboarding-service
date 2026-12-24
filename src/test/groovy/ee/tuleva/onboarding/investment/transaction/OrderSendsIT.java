package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Import(OrderSends.class)
@Transactional(propagation = NOT_SUPPORTED)
class OrderSendsIT {

  private static final Instant FILES_MADE_AT = Instant.parse("2026-11-02T08:58:00Z");
  private static final String FINGERPRINT = "ab".repeat(32);
  private static final OrderSender FUND_MANAGER =
      new OrderSender("staff1@tuleva.ee", "Fund Manager");

  @Autowired private OrderSends orderSends;
  @Autowired private TransactionBatchRepository batchRepository;
  @Autowired private JdbcClient jdbcClient;

  @AfterEach
  void cleanUp() {
    jdbcClient.sql("DELETE FROM investment_order_send_batch").update();
    jdbcClient.sql("DELETE FROM investment_order_send").update();
    batchRepository.deleteAll();
  }

  @Test
  void aDashboardSendIsReadBackWithItsBatchesPackageAndConfirmationEvidence() {
    List<Long> batchIds = List.of(batch(TUK75), batch(TUV100));
    var send =
        new OrderSend(
            LocalDate.parse("2026-11-02"),
            FILES_MADE_AT,
            2,
            FINGERPRINT,
            FUND_MANAGER,
            batchIds,
            new DashboardPackage("package-17", 3L, "staff2@tuleva.ee", "statement-1"),
            FILES_MADE_AT);

    long id = orderSends.record(send);

    assertThat(orderSends.find(id)).contains(new RecordedSend(id, send));
  }

  @Test
  void aTokenSendHasNoDashboardPackageAndMayHaveNoConfirmedFingerprint() {
    var send =
        new OrderSend(
            LocalDate.parse("2026-11-02"),
            FILES_MADE_AT,
            1,
            null,
            FUND_MANAGER,
            List.of(batch(TUK75)),
            null,
            FILES_MADE_AT);

    long id = orderSends.record(send);

    assertThat(orderSends.find(id)).contains(new RecordedSend(id, send));
  }

  @Test
  void theSameDashboardPackageVersionIsNotSentTwice() {
    var dashboardPackage =
        new DashboardPackage("package-17", 3L, "staff2@tuleva.ee", "statement-1");
    orderSends.record(dashboardSend(batch(TUK75), dashboardPackage));
    var again =
        dashboardSend(
            batch(TUV100),
            new DashboardPackage("package-17", 3L, "staff2@tuleva.ee", "statement-2"));

    assertThatThrownBy(() -> orderSends.record(again))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void aDashboardSendWithoutTheFingerprintItConfirmedIsNotRecorded() {
    var withoutFingerprint =
        new OrderSend(
            LocalDate.parse("2026-11-02"),
            FILES_MADE_AT,
            1,
            null,
            FUND_MANAGER,
            List.of(batch(TUK75)),
            new DashboardPackage("package-17", 3L, "staff2@tuleva.ee", "statement-1"),
            FILES_MADE_AT);

    assertThatThrownBy(() -> orderSends.record(withoutFingerprint))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void anUnknownSendIsNotFound() {
    assertThat(orderSends.find(404L)).isEmpty();
  }

  private static OrderSend dashboardSend(Long batchId, DashboardPackage dashboardPackage) {
    return new OrderSend(
        LocalDate.parse("2026-11-02"),
        FILES_MADE_AT,
        1,
        FINGERPRINT,
        FUND_MANAGER,
        List.of(batchId),
        dashboardPackage,
        FILES_MADE_AT);
  }

  private Long batch(TulevaFund fund) {
    return batchRepository
        .save(TransactionBatch.builder().fund(fund).createdBy("operator-1").build())
        .getId();
  }
}
