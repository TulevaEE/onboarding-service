package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.investment.series.SeriesSegment;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class KidFiguresTest {

  private static final BigDecimal ONGOING_CHARGES = new BigDecimal("0.005");
  private final CostsOverTimeCalculator costsOverTime = new CostsOverTimeCalculator();

  @Test
  void theFirstYearCostsAreTheOneYearRowOfTableOne() {
    var firstYear = costsOverTime.firstYearAtZeroNetReturn(ONGOING_CHARGES.doubleValue());

    assertThat(figuresWith(List.of(firstYear)).firstYearCosts()).isEqualTo(firstYear);
  }

  @Test
  void figuresWithoutTheOneYearRowHaveNoFirstYearCosts() {
    assertThatThrownBy(() -> figuresWith(List.of()).firstYearCosts())
        .isInstanceOf(IllegalStateException.class);
  }

  private static KidFigures figuresWith(List<KidCost> costs) {
    return new KidFigures(
        TKF100,
        List.of(new SeriesSegment("MSCI_ACWI", null)),
        LocalDate.of(2016, 9, 30),
        LocalDate.of(2026, 9, 30),
        LocalDate.of(2026, 9, 30),
        ONGOING_CHARGES,
        5,
        new BigDecimal("10000"),
        List.of(),
        costs);
  }
}
