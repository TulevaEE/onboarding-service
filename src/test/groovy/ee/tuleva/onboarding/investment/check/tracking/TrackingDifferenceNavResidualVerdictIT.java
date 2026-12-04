package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.investment.TrackingCheckType.BENCHMARK;
import static ee.tuleva.onboarding.investment.TrackingCheckType.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.TrackingCheckType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
class TrackingDifferenceNavResidualVerdictIT {

  private static final LocalDate CHECK_DATE = LocalDate.of(2026, 9, 15);
  private static final BigDecimal NAV_RESIDUAL_AT_THE_BREACH_THRESHOLD = new BigDecimal("0.005");
  private static final BigDecimal NAV_RESIDUAL_WITHIN_THE_THRESHOLD = new BigDecimal("0.0001");

  @Autowired TrackingDifferenceEventRepository repository;
  @Autowired TestEntityManager entityManager;
  @Autowired JdbcClient jdbcClient;

  @Test
  void aModelPortfolioCheckWhoseNavResidualBreachedStoresTrueInTheVerdictColumnAsInItsResult() {
    var id =
        saved(
            calculated(MODEL_PORTFOLIO)
                .navResidual(NAV_RESIDUAL_AT_THE_BREACH_THRESHOLD)
                .navResidualBreach(true)
                .build());

    assertThat(navResidualBreachColumn(id)).isTrue();
    assertThat(navResidualBreachInTheResult(id)).isEqualTo(true);
  }

  @Test
  void aModelPortfolioCheckWhoseNavResidualStayedWithinTheThresholdStoresFalseAsInItsResult() {
    var id =
        saved(
            calculated(MODEL_PORTFOLIO)
                .navResidual(NAV_RESIDUAL_WITHIN_THE_THRESHOLD)
                .navResidualBreach(false)
                .build());

    assertThat(navResidualBreachColumn(id)).isFalse();
    assertThat(navResidualBreachInTheResult(id)).isEqualTo(false);
  }

  @Test
  void aCheckThatNeverEvaluatedTheNavResidualStoresNoVerdict() {
    var id = saved(calculated(BENCHMARK).build());

    assertThat(navResidualBreachColumn(id)).isNull();
  }

  private long saved(TrackingDifferenceResult result) {
    var id = repository.saveAndFlush(TrackingDifferenceEventMapper.toEvent(result)).getId();
    entityManager.clear();
    return id;
  }

  private @Nullable Boolean navResidualBreachColumn(long id) {
    return jdbcClient
        .sql("SELECT nav_residual_breach FROM investment_tracking_difference_event WHERE id = :id")
        .param("id", id)
        .query((rs, rowNum) -> rs.getObject("nav_residual_breach", Boolean.class))
        .list()
        .getFirst();
  }

  private @Nullable Object navResidualBreachInTheResult(long id) {
    return repository.findById(id).orElseThrow().getResult().get("navResidualBreach");
  }

  private static TrackingDifferenceResult.TrackingDifferenceResultBuilder calculated(
      TrackingCheckType checkType) {
    return TrackingDifferenceResult.builder()
        .fund(TUK75)
        .checkDate(CHECK_DATE)
        .checkType(checkType)
        .trackingDifference(new BigDecimal("0.0002"))
        .fundReturn(new BigDecimal("0.0102"))
        .benchmarkReturn(new BigDecimal("0.0100"))
        .securityAttributions(List.of())
        .cashDrag(ZERO)
        .feeDrag(ZERO)
        .residual(ZERO)
        .benchmarkGapIsins(List.of());
  }
}
