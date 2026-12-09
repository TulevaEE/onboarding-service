package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.PevaRavaPhase.ACTIVE;
import static ee.tuleva.onboarding.investment.epis.PevaRavaPhase.IGNORE;
import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

@DataJpaTest
class PevaRavaCycleRepositoryTest {

  @Autowired private PevaRavaCycleRepository repository;
  @Autowired private InvestmentReportRepository reportRepository;
  @Autowired private EpisReportUploadRepository uploadRepository;

  @Test
  void save_persistsCycleAndSetsTimestamps() {
    PevaRavaCycleEntity saved =
        repository.save(
            PevaRavaCycleEntity.builder()
                .lockDate(LocalDate.of(2026, 3, 31))
                .execDate(LocalDate.of(2026, 5, 1))
                .phase(IGNORE)
                .build());

    assertThat(saved.getId()).isNotNull();
    assertThat(saved.getCreatedAt()).isNotNull();
    assertThat(saved.getUpdatedAt()).isNotNull();
    assertThat(repository.findById(saved.getId())).contains(saved);
  }

  @Test
  void findByExecDate_returnsMatchingCycle() {
    PevaRavaCycleEntity cycle =
        repository.save(
            PevaRavaCycleEntity.builder()
                .lockDate(LocalDate.of(2026, 3, 31))
                .execDate(LocalDate.of(2026, 5, 1))
                .phase(ACTIVE)
                .build());

    Optional<PevaRavaCycleEntity> found = repository.findByExecDate(LocalDate.of(2026, 5, 1));

    assertThat(found).contains(cycle);
  }

  @Test
  void findReportsByExecDate_takesTheNewestUploadOfEachReportForThatCycle() {
    Long cycleId = cycle(LocalDate.of(2026, 5, 1));
    Long otherCycleId = cycle(LocalDate.of(2026, 9, 1));
    uploads().forCycle(R17_PEVA, cycleId, LocalDate.of(2026, 4, 2));
    Long newerR17 = uploads().forCycle(R17_PEVA, cycleId, LocalDate.of(2026, 4, 3)).getId();
    uploads().forCycle(R21_RAVA, otherCycleId, LocalDate.of(2026, 4, 3));

    assertThat(repository.findReportsByExecDate(LocalDate.of(2026, 5, 1)))
        .contains(new PevaRavaCycleReports(newerR17, null));
    assertThat(repository.findReportsByExecDate(LocalDate.of(2027, 1, 4))).isEmpty();
  }

  @Test
  void findUploadsByExecDate_returnsTheDayEachReportWasLastUploaded() {
    Long cycleId = cycle(LocalDate.of(2026, 5, 4));
    uploads().forCycle(R17_PEVA, cycleId, LocalDate.of(2026, 4, 16));
    uploads().forCycle(R17_PEVA, cycleId, LocalDate.of(2026, 4, 18));
    uploads().forCycle(R21_RAVA, cycleId, LocalDate.of(2026, 4, 20));

    assertThat(repository.findUploadsByExecDate(LocalDate.of(2026, 5, 4)))
        .contains(new PevaRavaReportUploads(LocalDate.of(2026, 4, 18), LocalDate.of(2026, 4, 20)));
  }

  @Test
  void findUploadsByExecDate_leavesAReportNotYetUploadedEmptyAndAnUnknownCycleAbsent() {
    Long cycleId = cycle(LocalDate.of(2026, 5, 4));
    uploads().forCycle(R17_PEVA, cycleId, LocalDate.of(2026, 4, 16));

    assertThat(repository.findUploadsByExecDate(LocalDate.of(2026, 5, 4)))
        .contains(new PevaRavaReportUploads(LocalDate.of(2026, 4, 16), null));
    assertThat(repository.findUploadsByExecDate(LocalDate.of(2026, 9, 1))).isEmpty();
  }

  @Test
  void findCurrentCycle_returnsEarliestCycleWithExecDateOnOrAfterGivenDate() {
    repository.save(
        PevaRavaCycleEntity.builder()
            .lockDate(LocalDate.of(2025, 11, 30))
            .execDate(LocalDate.of(2026, 1, 1))
            .phase(IGNORE)
            .build());
    PevaRavaCycleEntity current =
        repository.save(
            PevaRavaCycleEntity.builder()
                .lockDate(LocalDate.of(2026, 3, 31))
                .execDate(LocalDate.of(2026, 5, 1))
                .phase(IGNORE)
                .build());
    repository.save(
        PevaRavaCycleEntity.builder()
            .lockDate(LocalDate.of(2026, 7, 31))
            .execDate(LocalDate.of(2026, 9, 1))
            .phase(IGNORE)
            .build());

    Optional<PevaRavaCycleEntity> found =
        repository.findTopByExecDateGreaterThanEqualOrderByExecDateAsc(LocalDate.of(2026, 4, 15));

    assertThat(found).contains(current);
  }

  private Long cycle(LocalDate execDate) {
    return repository
        .save(
            PevaRavaCycleEntity.builder()
                .lockDate(execDate.minusMonths(1))
                .execDate(execDate)
                .phase(ACTIVE)
                .build())
        .getId();
  }

  private EpisUploadFixture uploads() {
    return new EpisUploadFixture(reportRepository, uploadRepository);
  }
}
