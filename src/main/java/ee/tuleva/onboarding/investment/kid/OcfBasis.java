package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.OcfRateSource.CALCULATION_UNROUNDED;
import static ee.tuleva.onboarding.investment.kid.OcfRateSource.PUBLISHED_FIGURE;
import static ee.tuleva.onboarding.investment.kid.TransactionCostSource.KID_TRANSACTION_COST_FIGURE;
import static ee.tuleva.onboarding.investment.kid.TransactionCostSource.PUBLISHED_OCF;
import static java.math.RoundingMode.HALF_UP;
import static java.util.Objects.requireNonNull;

import com.fasterxml.jackson.annotation.JsonProperty;
import ee.tuleva.onboarding.investment.fees.ocf.KidFigure;
import ee.tuleva.onboarding.investment.fees.ocf.OcfSnapshot;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import org.jspecify.annotations.Nullable;

record OcfBasis(
    long publicationId,
    LocalDate validFrom,
    BigDecimal ongoingCharges,
    @Nullable CalculatedFrom calculatedFrom) {

  private static final int STORED_ONGOING_CHARGES_SCALE = 24;
  private static final int PUBLISHED_OCF_SCALE = 8;

  OcfBasis {
    ongoingCharges = asStored(ongoingCharges);
  }

  static OcfBasis given(KidFigure kid) {
    return new OcfBasis(kid.publicationId(), kid.validFrom(), kid.publishedOcf(), null);
  }

  static OcfBasis calculated(KidFigure kid, OcfSnapshot calculation) {
    return new OcfBasis(
        kid.publicationId(),
        kid.validFrom(),
        kid.publishedOcf(),
        new CalculatedFrom(snapshotIdOf(calculation), monthOf(calculation)));
  }

  static OcfBasis withTransactionCostFigure(
      KidFigure kid, OcfSnapshot calculation, KidOngoingCosts ongoingCosts) {
    return new OcfBasis(
        kid.publicationId(),
        kid.validFrom(),
        ongoingCosts.ongoingCharges(),
        new CalculatedFrom(
            snapshotIdOf(calculation), monthOf(calculation), ongoingCosts.transactionCosts().id()));
  }

  @JsonProperty
  OcfRateSource rateSource() {
    return calculatedFrom == null ? PUBLISHED_FIGURE : CALCULATION_UNROUNDED;
  }

  TransactionCostSource transactionCostSource() {
    return kidTransactionCostId() == null ? PUBLISHED_OCF : KID_TRANSACTION_COST_FIGURE;
  }

  @Nullable Long kidTransactionCostId() {
    return calculatedFrom == null ? null : calculatedFrom.kidTransactionCostId();
  }

  private static BigDecimal asStored(BigDecimal ongoingCharges) {
    var significant =
        ongoingCharges.setScale(STORED_ONGOING_CHARGES_SCALE, HALF_UP).stripTrailingZeros();
    return significant.scale() < PUBLISHED_OCF_SCALE
        ? significant.setScale(PUBLISHED_OCF_SCALE)
        : significant;
  }

  private static long snapshotIdOf(OcfSnapshot calculation) {
    return requireNonNull(calculation.id(), "A published OCF calculation has an id");
  }

  private static YearMonth monthOf(OcfSnapshot calculation) {
    return YearMonth.from(calculation.snapshotMonth());
  }

  record CalculatedFrom(long snapshotId, YearMonth month, @Nullable Long kidTransactionCostId) {

    CalculatedFrom(long snapshotId, YearMonth month) {
      this(snapshotId, month, null);
    }
  }
}
