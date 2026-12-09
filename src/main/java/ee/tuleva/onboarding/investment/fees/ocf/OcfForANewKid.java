package ee.tuleva.onboarding.investment.fees.ocf;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;

public record OcfForANewKid(
    long calculationId,
    YearMonth month,
    int version,
    LocalDate validFrom,
    BigDecimal publishedOcf,
    BigDecimal transactionCostRate) {

  public static OcfForANewKid inForce(KidFigure kid, OcfSnapshot calculation) {
    return new OcfForANewKid(
        calculation.storedId(),
        YearMonth.from(calculation.snapshotMonth()),
        calculation.version(),
        kid.validFrom(),
        kid.publishedOcf(),
        calculation.transactionCostRate());
  }

  @JsonProperty
  public BigDecimal managementAndOtherCosts() {
    return publishedOcf.subtract(transactionCostRate);
  }
}
