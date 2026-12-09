package ee.tuleva.onboarding.investment.epis;

import static com.fasterxml.jackson.annotation.JsonTypeInfo.Id.NAME;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import java.time.LocalDate;
import java.time.YearMonth;

@JsonTypeInfo(use = NAME, property = "kind")
public sealed interface EpisReportPeriod {

  @JsonTypeName("DATA_DATE")
  record DataDate(LocalDate dataDate) implements EpisReportPeriod {}

  @JsonTypeName("DATA_DATE_IN_PEVA_RAVA_CYCLE")
  record DataDateInCycle(LocalDate dataDate, PevaRavaCycle cycle) implements EpisReportPeriod {}

  @JsonTypeName("PAYMENT_MONTH")
  record PaymentMonth(YearMonth paymentMonth) implements EpisReportPeriod {}

  @JsonTypeName("PEVA_RAVA_CYCLE")
  record TiedToCycle(PevaRavaCycle cycle) implements EpisReportPeriod {}
}
