package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;

record DocumentLimit(
    TulevaFund fund, String isin, LocalDate effectiveDate, BigDecimal soft, BigDecimal hard)
    implements IsinRow {

  static DocumentLimit of(DocumentRow row) {
    return new DocumentLimit(
        row.fund(),
        row.isin(),
        row.effectiveDate(),
        row.decimal("softLimitPercent"),
        row.decimal("hardLimitPercent"));
  }
}
