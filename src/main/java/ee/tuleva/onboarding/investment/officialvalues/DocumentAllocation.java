package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;

record DocumentAllocation(
    TulevaFund fund, String isin, LocalDate effectiveDate, BigDecimal weightPercent)
    implements IsinRow {

  static DocumentAllocation of(DocumentRow row) {
    return new DocumentAllocation(
        row.fund(), row.isin(), row.effectiveDate(), row.decimal("weightPercent"));
  }

  BigDecimal weight() {
    return weightPercent.movePointLeft(2);
  }
}
