package ee.tuleva.onboarding.savings.fund.nav;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

record NavReportFixture(NavReportRepository navReportRepository) {

  UUID calculation(TulevaFund fund, LocalDate navDate) {
    var calculationId = UUID.randomUUID();
    navReportRepository.saveAll(
        List.of(
            NavReportRow.builder()
                .navDate(navDate)
                .fundCode(fund.getCode())
                .accountType("NAV")
                .accountName("Net Asset Value")
                .quantity(BigDecimal.ONE)
                .marketPrice(new BigDecimal("1.20000"))
                .marketValue(new BigDecimal("1.20000"))
                .calculationId(calculationId)
                .build()));
    return calculationId;
  }

  void sentToSeb(TulevaFund fund, LocalDate navDate) {
    navReportRepository.markAsPublished(calculation(fund, navDate));
  }
}
