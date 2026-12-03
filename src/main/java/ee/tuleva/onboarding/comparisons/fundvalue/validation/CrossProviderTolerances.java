package ee.tuleva.onboarding.comparisons.fundvalue.validation;

import static ee.tuleva.onboarding.comparisons.fundvalue.validation.InstrumentSource.DATABASE_SCALE;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Severity.CRITICAL;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Severity.INFO;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValueIntegrityThresholds;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Discrepancy;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Severity;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.SourceValue;
import ee.tuleva.onboarding.instrument.InstrumentReference;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

record CrossProviderTolerances(BigDecimal fullPrecisionPercent, BigDecimal roundedPricePercent) {

  private static final BigDecimal HUNDRED = new BigDecimal("100");
  private static final BigDecimal HALF_A_UNIT = new BigDecimal("0.5");
  private static final int COARSEST_DEUTSCHE_BOERSE_CHART_DECIMALS = 2;

  static CrossProviderTolerances asOf(FundValueIntegrityThresholds thresholds, LocalDate date) {
    return new CrossProviderTolerances(
        thresholds.crossProviderTolerancePercent(date),
        thresholds.roundedPriceTolerancePercent(date));
  }

  Optional<Discrepancy> discrepancy(
      InstrumentReference instrument,
      LocalDate date,
      SourceValues anchor,
      SourceValues compared,
      List<SourceValue> allSourceValues) {
    int scale = Math.min(anchor.source().scale(), compared.source().scale());
    BigDecimal anchorValue = anchor.valueOn(date).setScale(scale, HALF_UP);
    BigDecimal comparedValue = compared.valueOn(date).setScale(scale, HALF_UP);
    BigDecimal percentageDiff = percentageDifference(anchorValue, comparedValue);
    BigDecimal difference = anchorValue.subtract(comparedValue).abs();
    BigDecimal roundingAllowance =
        deutscheBoerseClose(anchor.source(), anchorValue, compared.source(), comparedValue)
            .map(CrossProviderTolerances::halfAUnitOfItsLastDecimal)
            .orElse(ZERO);
    if (percentageDiff.compareTo(tolerancePercent(anchor.source(), compared.source())) <= 0
        || difference.compareTo(roundingAllowance) <= 0) {
      return Optional.empty();
    }
    Severity severity = compared.source().name().equals("Yahoo") ? INFO : CRITICAL;
    return Optional.of(
        new Discrepancy(
            instrument.getDisplayName()
                + " ("
                + anchor.source().displayName()
                + " vs "
                + compared.source().displayName()
                + ")",
            date,
            anchorValue,
            comparedValue,
            difference,
            percentageDiff,
            severity,
            anchor.source().name() + " vs " + compared.source().name(),
            allSourceValues));
  }

  private BigDecimal tolerancePercent(InstrumentSource anchor, InstrumentSource compared) {
    return Math.min(anchor.scale(), compared.scale()) < DATABASE_SCALE
        ? roundedPricePercent
        : fullPrecisionPercent;
  }

  private static Optional<BigDecimal> deutscheBoerseClose(
      InstrumentSource anchor,
      BigDecimal anchorValue,
      InstrumentSource compared,
      BigDecimal comparedValue) {
    if (anchor.isDeutscheBoerse()) {
      return Optional.of(anchorValue);
    }
    if (compared.isDeutscheBoerse()) {
      return Optional.of(comparedValue);
    }
    return Optional.empty();
  }

  private static BigDecimal halfAUnitOfItsLastDecimal(BigDecimal deutscheBoerseClose) {
    int decimals =
        Math.max(
            deutscheBoerseClose.stripTrailingZeros().scale(),
            COARSEST_DEUTSCHE_BOERSE_CHART_DECIMALS);
    return HALF_A_UNIT.movePointLeft(decimals);
  }

  private static BigDecimal percentageDifference(BigDecimal anchorValue, BigDecimal comparedValue) {
    if (anchorValue.compareTo(ZERO) == 0) {
      return comparedValue.compareTo(ZERO) == 0 ? ZERO : HUNDRED;
    }
    return anchorValue
        .subtract(comparedValue)
        .abs()
        .multiply(HUNDRED)
        .divide(anchorValue.abs(), 4, HALF_UP);
  }
}
