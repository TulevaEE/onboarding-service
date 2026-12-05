package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

interface FundRow {

  TulevaFund fund();

  LocalDate effectiveDate();

  RowKey key();

  record RowKey(TulevaFund fund, @Nullable String isin) {}
}
