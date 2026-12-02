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

record CrossProviderTolerances(
    BigDecimal fullPrecisionPercent,
    BigDecimal roundedPricePercent,
    BigDecimal deutscheBoerseRoundingAllowance) {

  private static final BigDecimal HUNDRED = new BigDecimal("100");

  static CrossProviderTolerances asOf(FundValueIntegrityThresholds thresholds, LocalDate date) {
    return new CrossProviderTolerances(
        thresholds.crossProviderTolerancePercent(date),
        thresholds.roundedPriceTolerancePercent(date),
        thresholds.deutscheBoerseRoundingAllowance(date));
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
    if (accepts(anchor.source(), compared.source(), difference, percentageDiff)) {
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

  private boolean accepts(
      InstrumentSource anchor,
      InstrumentSource compared,
      BigDecimal difference,
      BigDecimal percentageDifference) {
    return percentageDifference.compareTo(tolerancePercent(anchor, compared)) <= 0
        || difference.compareTo(roundingAllowance(anchor, compared)) <= 0;
  }

  private BigDecimal tolerancePercent(InstrumentSource anchor, InstrumentSource compared) {
    return Math.min(anchor.scale(), compared.scale()) < DATABASE_SCALE
        ? roundedPricePercent
        : fullPrecisionPercent;
  }

  private BigDecimal roundingAllowance(InstrumentSource anchor, InstrumentSource compared) {
    return anchor.isDeutscheBoerse() || compared.isDeutscheBoerse()
        ? deutscheBoerseRoundingAllowance
        : ZERO;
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
