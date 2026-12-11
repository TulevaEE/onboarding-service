package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;

record DocumentFundLimit(
    TulevaFund fund,
    LocalDate effectiveDate,
    BigDecimal reserveSoft,
    BigDecimal reserveHard,
    BigDecimal minTransaction)
    implements FundRow {

  static DocumentFundLimit of(DocumentRow row) {
    return new DocumentFundLimit(
        row.fund(),
        row.effectiveDate(),
        row.decimal("reserveSoft"),
        row.decimal("reserveHard"),
        row.decimal("minTransaction"));
  }

  @Override
  public RowKey key() {
    return new RowKey(fund, null);
  }
}
