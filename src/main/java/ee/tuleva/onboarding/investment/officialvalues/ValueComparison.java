package ee.tuleva.onboarding.investment.officialvalues;

import static java.util.Comparator.comparing;
import static java.util.Comparator.naturalOrder;
import static java.util.Comparator.nullsFirst;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

final class ValueComparison {

  static final Comparator<Difference> IN_FUND_ISIN_AND_FIELD_ORDER =
      comparing(Difference::fund)
          .thenComparing(Difference::isin, nullsFirst(naturalOrder()))
          .thenComparing(Difference::field);

  private ValueComparison() {}

  static Optional<Difference> difference(
      TulevaFund fund,
      @Nullable String isin,
      ValueField field,
      @Nullable BigDecimal inDocument,
      @Nullable BigDecimal inDatabase) {
    if (inDocument != null && inDatabase != null && inDocument.compareTo(inDatabase) == 0) {
      return Optional.empty();
    }
    if (inDocument == null && inDatabase == null) {
      return Optional.empty();
    }
    return Optional.of(
        new Difference(fund, isin, field, asWritten(inDocument), asStored(inDatabase)));
  }

  static @Nullable String asWritten(@Nullable BigDecimal value) {
    return value == null ? null : value.toPlainString();
  }

  static @Nullable String asStored(@Nullable BigDecimal value) {
    return value == null ? null : value.stripTrailingZeros().toPlainString();
  }
}
