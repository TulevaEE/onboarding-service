package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.position.AccountType.CASH;
import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.POSITIONS;
import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.epis.EpisReportStackConfiguration;
import ee.tuleva.onboarding.investment.epis.EpisReportUploadRepository;
import ee.tuleva.onboarding.investment.epis.EpisUploadFixture;
import ee.tuleva.onboarding.investment.epis.PevaRavaCycleEntity;
import ee.tuleva.onboarding.investment.epis.PevaRavaCycleRepository;
import ee.tuleva.onboarding.investment.epis.PevaRavaFlowService;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({
  EpisReportStackConfiguration.class,
  PevaRavaFlowService.class,
  PevaRavaForecastReader.class,
  CalculationInputReader.class
})
class CalculationInputReaderIT {

  private static final LocalDate TRADE_DAY = LocalDate.of(2026, 12, 22);
  private static final LocalDate POSITION_DATE = LocalDate.of(2026, 12, 21);
  private static final LocalDate DECEMBER_EXECUTION_CYCLE_DATE = LocalDate.of(2027, 1, 4);

  @Autowired CalculationInputReader reader;
  @Autowired InvestmentReportRepository reportRepository;
  @Autowired EpisReportUploadRepository uploadRepository;
  @Autowired PevaRavaCycleRepository cycleRepository;
  @Autowired FundPositionRepository fundPositionRepository;

  @Test
  void aPevaRavaFundsCalculationReadsTheNewestUploadOfEachPeriodAndItsPositionsReport() {
    Uploads uploads = theDaysUploads();
    Long positionsReportId = positionsReport(TUK75, POSITION_DATE, TRADE_DAY);
    positionsReport(TUK75, LocalDate.of(2026, 12, 18), POSITION_DATE);

    assertThat(reader.read(TUK75, TRADE_DAY, POSITION_DATE))
        .isEqualTo(
            new CalculationInputs(
                uploads.r16(), uploads.r17(), uploads.r21(), uploads.r45(), positionsReportId));
  }

  @Test
  void aFundOutsidePevaRavaReadsNoR17OrR21() {
    Uploads uploads = theDaysUploads();

    assertThat(reader.read(TUV100, TRADE_DAY, POSITION_DATE))
        .isEqualTo(new CalculationInputs(uploads.r16(), null, null, uploads.r45(), null));
  }

  @Test
  void aFundWithoutR16FlowsReadsOnlyTheR45() {
    Uploads uploads = theDaysUploads();

    assertThat(reader.read(TKF100, TRADE_DAY, POSITION_DATE))
        .isEqualTo(new CalculationInputs(null, null, null, uploads.r45(), null));
  }

  private Uploads theDaysUploads() {
    EpisUploadFixture fixture = new EpisUploadFixture(reportRepository, uploadRepository);
    Long cycleId =
        cycleRepository
            .save(
                PevaRavaCycleEntity.builder()
                    .lockDate(LocalDate.of(2026, 11, 30))
                    .execDate(DECEMBER_EXECUTION_CYCLE_DATE)
                    .build())
            .getId();
    fixture.forCycle(R17_PEVA, cycleId, LocalDate.of(2026, 12, 3));
    Long r17 = fixture.forCycle(R17_PEVA, cycleId, LocalDate.of(2026, 12, 4)).getId();
    fixture.forCycle(R21_RAVA, cycleId, LocalDate.of(2026, 12, 3));
    Long r21 = fixture.forCycle(R21_RAVA, cycleId, LocalDate.of(2026, 12, 4)).getId();
    fixture.r16(YearMonth.of(2026, 12), LocalDate.of(2026, 12, 3));
    Long r16 = fixture.r16(YearMonth.of(2026, 12), LocalDate.of(2026, 12, 4)).getId();
    fixture.r16(YearMonth.of(2026, 11), LocalDate.of(2026, 12, 5));
    fixture.r45(TRADE_DAY, "R45");
    Long r45 = fixture.r45(TRADE_DAY, "R45").getId();
    fixture.r45(POSITION_DATE, "R45");
    return new Uploads(r16, r17, r21, r45);
  }

  private Long positionsReport(TulevaFund fund, LocalDate navDate, LocalDate reportDate) {
    Long reportId =
        reportRepository
            .save(
                InvestmentReport.builder()
                    .provider(SEB)
                    .reportType(POSITIONS)
                    .reportDate(reportDate)
                    .createdAt(Instant.now())
                    .build())
            .getId();
    fundPositionRepository.save(
        FundPosition.builder()
            .navDate(navDate)
            .reportDate(reportDate)
            .fund(fund)
            .accountType(CASH)
            .accountName("Cash account")
            .marketValue(new BigDecimal("1000.00"))
            .currency("EUR")
            .createdAt(Instant.now())
            .updatedAt(Instant.now())
            .build());
    return reportId;
  }

  private record Uploads(Long r16, Long r17, Long r21, Long r45) {}
}
