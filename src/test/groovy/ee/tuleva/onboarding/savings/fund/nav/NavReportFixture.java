package ee.tuleva.onboarding.savings.fund.nav;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

record NavReportFixture(NavReportRepository navReportRepository) {

  static final String NAV_PER_UNIT = "1.20000";
  static final String AUM = "900000.00";

  UUID calculation(TulevaFund fund, LocalDate navDate) {
    var calculationId = UUID.randomUUID();
    navReportRepository.saveAll(
        List.of(
            NavReportRow.builder()
                .navDate(navDate)
                .fundCode(fund.getCode())
                .accountType("UNITS")
                .accountName("Total outstanding units:")
                .quantity(new BigDecimal("750000.000"))
                .marketPrice(new BigDecimal(NAV_PER_UNIT))
                .marketValue(new BigDecimal(AUM))
                .calculationId(calculationId)
                .build(),
            NavReportRow.builder()
                .navDate(navDate)
                .fundCode(fund.getCode())
                .accountType("NAV")
                .accountName("Net Asset Value")
                .quantity(BigDecimal.ONE)
                .marketPrice(new BigDecimal(NAV_PER_UNIT))
                .marketValue(new BigDecimal(NAV_PER_UNIT))
                .calculationId(calculationId)
                .build()));
    return calculationId;
  }

  void sentToSeb(TulevaFund fund, LocalDate navDate) {
    navReportRepository.markAsPublished(calculation(fund, navDate));
  }
}
