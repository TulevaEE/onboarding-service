package ee.tuleva.onboarding.investment.report.publishing.data;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.report.publishing.InvestmentReportFiles;
import ee.tuleva.onboarding.investment.report.publishing.InvestmentReportRefusedException;
import ee.tuleva.onboarding.investment.report.publishing.pdf.InvestmentReportPdfGenerator;
import ee.tuleva.onboarding.investment.transaction.PortfolioCostBasisService;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRow;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import({
  InvestmentReportFiles.class,
  InvestmentReportDataService.class,
  PublicHolidays.class,
  InvestmentReportMonthEndNavIT.InDecember.class
})
class InvestmentReportMonthEndNavIT {

  private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
  private static final LocalDate OCTOBER_29 = LocalDate.of(2026, 10, 29);
  private static final LocalDate OCTOBER_30 = LocalDate.of(2026, 10, 30);
  private static final LocalDate NOVEMBER_2 = LocalDate.of(2026, 11, 2);

  @Autowired private NavReportRepository navReportRepository;
  @Autowired private InvestmentReportDataService dataService;
  @Autowired private InvestmentReportFiles files;

  @MockitoBean private PortfolioCostBasisService costBasisService;
  @MockitoBean private InvestmentReportRowsBuilder rowsBuilder;
  @MockitoBean private InvestmentReportPdfGenerator pdfGenerator;

  @TestConfiguration
  static class InDecember {
    @Bean
    Clock clock() {
      return Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC);
    }
  }

  @Test
  void refusesTheReportWhileTheMonthEndCalculationIsSavedButUnpublished() {
    publishedCalculation(TUK75, OCTOBER_29);
    unpublishedCalculation(TUK75, OCTOBER_30);

    assertThatThrownBy(() -> files.fileFor(TUK75, OCTOBER))
        .isInstanceOf(InvestmentReportRefusedException.class);
    verifyNoInteractions(pdfGenerator);
  }

  @Test
  void refusesTheReportWhenOnlyAnotherFundPublishedTheMonthEnd() {
    publishedCalculation(TUK75, OCTOBER_29);
    publishedCalculation(TUK00, OCTOBER_30);

    assertThatThrownBy(() -> files.fileFor(TUK75, OCTOBER))
        .isInstanceOf(InvestmentReportRefusedException.class);
    verifyNoInteractions(pdfGenerator);
  }

  @Test
  void refusesTheReportWhenTheFundsOnlyPublishedNavIsOfTheNextMonth() {
    publishedCalculation(TUK75, NOVEMBER_2);

    assertThatThrownBy(() -> files.fileFor(TUK75, OCTOBER))
        .isInstanceOf(InvestmentReportRefusedException.class);
    verifyNoInteractions(pdfGenerator);
  }

  @Test
  void answersTheMonthEndNavDateOncePublishingItsCalculationClearsTheRefusal() {
    publishedCalculation(TUK75, OCTOBER_29);
    var monthEnd = unpublishedCalculation(TUK75, OCTOBER_30);
    publishedCalculation(TUK75, NOVEMBER_2);
    assertThat(dataService.findNavDate(TUK75, OCTOBER)).contains(OCTOBER_29);

    navReportRepository.markAsPublished(monthEnd);

    assertThat(dataService.findNavDate(TUK75, OCTOBER)).contains(OCTOBER_30);
  }

  private void publishedCalculation(TulevaFund fund, LocalDate navDate) {
    navReportRepository.markAsPublished(unpublishedCalculation(fund, navDate));
  }

  private UUID unpublishedCalculation(TulevaFund fund, LocalDate navDate) {
    var calculationId = UUID.randomUUID();
    navReportRepository.save(
        NavReportRow.builder()
            .navDate(navDate)
            .fundCode(fund.getCode())
            .accountType("UNITS")
            .accountName("Total")
            .quantity(new BigDecimal("1000000"))
            .marketPrice(new BigDecimal("1.5"))
            .marketValue(new BigDecimal("1500000"))
            .calculationId(calculationId)
            .build());
    return calculationId;
  }
}
