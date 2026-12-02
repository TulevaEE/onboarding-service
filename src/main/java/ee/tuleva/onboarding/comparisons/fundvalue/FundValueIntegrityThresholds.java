package ee.tuleva.onboarding.comparisons.fundvalue;

import java.math.BigDecimal;
import java.time.LocalDate;

public interface FundValueIntegrityThresholds {

  int maxSourceLagWorkingDays(LocalDate asOf);

  BigDecimal crossProviderTolerancePercent(LocalDate asOf);

  BigDecimal roundedPriceTolerancePercent(LocalDate asOf);

  BigDecimal deutscheBoerseRoundingAllowance(LocalDate asOf);
}
