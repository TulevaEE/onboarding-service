package ee.tuleva.onboarding.investment.fees.ocf;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;

@DataJpaTest
@Import(OcfPublicationReadConfiguration.class)
class OcfPublicationTransactionCostIT {

  private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
  private static final LocalDate KID_DATE = LocalDate.of(2027, 1, 12);
  private static final String PUBLISHED_IN = "KID 12.01.2027";
  private static final OcfAudit NO_AUDIT =
      new OcfAudit(
          null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
          null, null, null);

  @Autowired private OcfPublicationService service;
  @Autowired private OcfSnapshotRepository snapshots;
  @Autowired private JdbcClient jdbcClient;

  @BeforeEach
  void theNovemberCalculationAndTheFeeOnTheKidDate() {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_fee_rate (fund_code, fee_type, annual_rate, rate_source, valid_from)
            VALUES ('TKF100', 'MANAGEMENT', 0.00200000, 'FIXED', :validFrom)
            """)
        .param("validFrom", LocalDate.of(2026, 10, 1))
        .update();
    snapshots.save(
        OcfSnapshot.computed(
            TKF100.getCode(),
            NOVEMBER.atDay(1),
            new BigDecimal("0.00200000"),
            BigDecimal.ZERO,
            new BigDecimal("0.00240000"),
            new BigDecimal("0.00240000"),
            RebateBasis.NET,
            new BigDecimal("0.00010000"),
            BigDecimal.ZERO,
            new BigDecimal("0.00450000"),
            true,
            "{\"gaps\":[]}",
            NO_AUDIT),
        List.of());
  }

  @Test
  void aKidPublishedWithItsTransactionCostFigureRecordsThatFigure() {
    var figure = transactionCostRow(TKF100, "KID_FIGURE");

    service.publish(request(figure));

    assertThat(recordedTransactionCostIds()).containsExactly(figure);
  }

  @Test
  void aKidPublishedWithoutATransactionCostFigureRecordsNone() {
    service.publish(request(null));

    assertThat(recordedTransactionCostIds()).containsExactly((Long) null);
  }

  @Test
  void anotherFundsTransactionCostFigureIsABadRequestAndNothingIsRecorded() {
    var anotherFunds = transactionCostRow(TulevaFund.TUK75, "KID_FIGURE");

    assertThatThrownBy(() -> service.publish(request(anotherFunds)))
        .isInstanceOf(InvalidOcfPublicationRequestException.class);
    assertThat(recordedTransactionCostIds()).isEmpty();
    assertThat(theCalculation().publishedAt()).isNull();
  }

  @Test
  void anActualPeriodInsteadOfAKidFigureIsABadRequestAndNothingIsRecorded() {
    var actualPeriod = transactionCostRow(TKF100, "ACTUAL_PERIOD");

    assertThatThrownBy(() -> service.publish(request(actualPeriod)))
        .isInstanceOf(InvalidOcfPublicationRequestException.class);
    assertThat(recordedTransactionCostIds()).isEmpty();
    assertThat(theCalculation().publishedAt()).isNull();
  }

  @Test
  void aFigureFromDataReachingTheKidDateIsABadRequestAndNothingIsRecorded() {
    var fromLaterData = transactionCostRow(TKF100, "KID_FIGURE", KID_DATE);

    assertThatThrownBy(() -> service.publish(request(fromLaterData)))
        .isInstanceOf(InvalidOcfPublicationRequestException.class);
    assertThat(recordedTransactionCostIds()).isEmpty();
    assertThat(theCalculation().publishedAt()).isNull();
  }

  @Test
  void anUnknownTransactionCostFigureIsABadRequestAndNothingIsRecorded() {
    assertThatThrownBy(() -> service.publish(request(-1L)))
        .isInstanceOf(InvalidOcfPublicationRequestException.class);
    assertThat(recordedTransactionCostIds()).isEmpty();
  }

  @Test
  void aGivenFigureWithATransactionCostFigureIsABadRequestBecauseItHasNoCalculationToSplit() {
    var figure = transactionCostRow(TKF100, "KID_FIGURE");

    assertThatThrownBy(
            () ->
                service.publishGiven(
                    new OcfGivenPublicationRequest(
                        TKF100,
                        KID_DATE,
                        new BigDecimal("0.00450000"),
                        2,
                        OcfPublicationBasis.MONTHLY_ESTIMATE,
                        null,
                        null,
                        PUBLISHED_IN,
                        "portfolio-manager",
                        "the KID in force",
                        figure)))
        .isInstanceOf(InvalidOcfPublicationRequestException.class);
    assertThat(recordedTransactionCostIds()).isEmpty();
  }

  private OcfPublicationRequest request(@Nullable Long kidTransactionCostId) {
    var preview = service.preview(TKF100, NOVEMBER, KID_DATE);
    return new OcfPublicationRequest(
        TKF100,
        NOVEMBER,
        preview.version(),
        preview.calculationFingerprint(),
        KID_DATE,
        preview.publishedOcf(),
        PUBLISHED_IN,
        "portfolio-manager",
        "the monthly estimate",
        kidTransactionCostId);
  }

  private OcfSnapshot theCalculation() {
    return snapshots.findByFundAndMonth(TKF100.getCode(), NOVEMBER.atDay(1)).orElseThrow();
  }

  private List<@Nullable Long> recordedTransactionCostIds() {
    return jdbcClient
        .sql("SELECT kid_transaction_cost_id FROM investment_ocf_publication ORDER BY id")
        .query((rs, rowNum) -> rs.getObject("kid_transaction_cost_id", Long.class))
        .list();
  }

  private long transactionCostRow(TulevaFund fund, String kind) {
    return transactionCostRow(fund, kind, LocalDate.of(2026, 11, 30));
  }

  private long transactionCostRow(TulevaFund fund, String kind, LocalDate dataDate) {
    var kidFigure = "KID_FIGURE".equals(kind);
    var keyHolder = new GeneratedKeyHolder();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_kid_transaction_cost
              (fund_code, kind, period_start, period_end, implicit_costs, direct_fees,
               traded_value, average_net_assets, actual_period_end, actual_implicit_costs,
               actual_direct_fees, actual_traded_value, actual_average_net_assets,
               estimated_cost_per_traded_value, calculated_at)
            VALUES
              (:fundCode, :kind, DATE '2026-02-02', :dataDate, 1500, 0, 6000000,
               20000000, :actualPeriodEnd, :actualImplicitCosts, :actualDirectFees,
               :actualTradedValue, :actualAverageNetAssets, :estimatedCostPerTradedValue,
               CURRENT_TIMESTAMP)
            """)
        .param("fundCode", fund.getCode())
        .param("kind", kind)
        .param("dataDate", dataDate)
        .param("actualPeriodEnd", kidFigure ? LocalDate.of(2026, 8, 1) : null)
        .param("actualImplicitCosts", kidFigure ? new BigDecimal("900") : null)
        .param("actualDirectFees", kidFigure ? BigDecimal.ZERO : null)
        .param("actualTradedValue", kidFigure ? BigDecimal.ZERO : null)
        .param("actualAverageNetAssets", kidFigure ? new BigDecimal("20000000") : null)
        .param("estimatedCostPerTradedValue", kidFigure ? new BigDecimal("0.00009") : null)
        .update(keyHolder, "id");
    return requireNonNull(keyHolder.getKey()).longValue();
  }
}
