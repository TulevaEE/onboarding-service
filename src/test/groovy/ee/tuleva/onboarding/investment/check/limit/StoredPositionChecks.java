package ee.tuleva.onboarding.investment.check.limit;

import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.HARD;
import static ee.tuleva.onboarding.investment.check.limit.CheckType.POSITION;
import static ee.tuleva.onboarding.investment.check.limit.PositionBreach.LimitBasis.LIMIT_ROW;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class StoredPositionChecks {

  private final LimitCheckEventRepository repository;

  public void store(
      TulevaFund fund, String isin, BreachSeverity severity, LocalDate... checkDates) {
    for (LocalDate checkDate : checkDates) {
      store(fund, checkDate, List.of(position(fund, isin, severity)));
    }
  }

  public void storeWithoutPositions(TulevaFund fund, LocalDate checkDate) {
    store(fund, checkDate, List.of());
  }

  public void deleteAll() {
    repository.deleteAll();
  }

  private void store(TulevaFund fund, LocalDate checkDate, List<PositionBreach> positions) {
    repository.save(
        LimitCheckEvent.builder()
            .fund(fund)
            .checkDate(checkDate)
            .checkType(POSITION)
            .breachesFound(positions.stream().anyMatch(position -> position.severity() == HARD))
            .result(Map.of("breaches", positions, "grossAssetValue", new BigDecimal("1000000")))
            .build());
  }

  private static PositionBreach position(TulevaFund fund, String isin, BreachSeverity severity) {
    return new PositionBreach(
        fund,
        isin,
        "Position " + isin,
        new BigDecimal("21.00"),
        new BigDecimal("19.00"),
        new BigDecimal("20.00"),
        severity,
        LIMIT_ROW);
  }
}
