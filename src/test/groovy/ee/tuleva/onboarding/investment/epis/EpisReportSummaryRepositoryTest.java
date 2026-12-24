package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportType.R45;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.ReportType;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

@DataJpaTest
class EpisReportSummaryRepositoryTest {

  @Autowired private EpisReportSummaryRepository repository;
  @Autowired private InvestmentReportRepository investmentReportRepository;
  @Autowired private EpisReportUploadRepository uploadRepository;

  @Test
  void save_persistsJsonbDataAndSetsCreatedAt() {
    Long uploadId = savedUpload(LocalDate.of(2026, 6, 10));

    EpisReportSummary saved =
        repository.save(
            EpisReportSummary.builder()
                .uploadId(uploadId)
                .reportType(R45)
                .reportDate(LocalDate.of(2026, 6, 10))
                .fund(TUK75)
                .fundIsin(TUK75.getIsin())
                .data(Map.of("inflowEur", 150000.00, "outflowEur", 230000.00, "netEur", -80000.00))
                .build());

    assertThat(saved.getId()).isNotNull();
    assertThat(saved.getCreatedAt()).isNotNull();
    Optional<EpisReportSummary> found = repository.findById(saved.getId());
    assertThat(found).isPresent();
    assertThat(found.get().getData())
        .isEqualTo(Map.of("inflowEur", 150000.00, "outflowEur", 230000.00, "netEur", -80000.00));
    assertThat(found.get().getFund()).isEqualTo(TUK75);
    assertThat(found.get().getReportType()).isEqualTo(R45);
  }

  @Test
  void findByUploadIdAndFund_readsThatUploadsRowForTheFund() {
    Long olderUpload = savedUpload(LocalDate.of(2026, 6, 10));
    Long newerUpload = savedUpload(LocalDate.of(2026, 6, 10));
    repository.save(summary(olderUpload, R45, LocalDate.of(2026, 6, 10)));
    EpisReportSummary newer = repository.save(summary(newerUpload, R45, LocalDate.of(2026, 6, 10)));

    assertThat(repository.findByUploadIdAndFund(newerUpload, TUK75)).contains(newer);
    assertThat(repository.findByUploadIdAndFund(newerUpload, TUK00)).isEmpty();
  }

  @Test
  void findByUploadId_returnsOnlyThatUploadsRows() {
    Long yesterdays = savedUpload(LocalDate.of(2026, 6, 9));
    Long todays = savedUpload(LocalDate.of(2026, 6, 10));
    repository.save(summary(yesterdays, R45, LocalDate.of(2026, 6, 9)));
    EpisReportSummary today = repository.save(summary(todays, R45, LocalDate.of(2026, 6, 10)));

    assertThat(repository.findByUploadId(todays)).containsExactly(today);
  }

  private EpisReportSummary summary(Long uploadId, ReportType reportType, LocalDate reportDate) {
    return EpisReportSummary.builder()
        .uploadId(uploadId)
        .reportType(reportType)
        .reportDate(reportDate)
        .fund(TUK75)
        .fundIsin(TUK75.getIsin())
        .data(Map.of("pikUnits", 1234.567890))
        .build();
  }

  private Long savedUpload(LocalDate dataDate) {
    return new EpisUploadFixture(investmentReportRepository, uploadRepository)
        .r45(dataDate, "R45")
        .getId();
  }
}
