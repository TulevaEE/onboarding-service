package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.position.AccountType.CASH;
import static ee.tuleva.onboarding.investment.report.ReportType.POSITIONS;
import static ee.tuleva.onboarding.investment.report.ReportType.R45;
import static ee.tuleva.onboarding.investment.transaction.TradePrepInputStatus.BLOCKING;
import static ee.tuleva.onboarding.investment.transaction.TradePrepInputStatus.OK;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.epis.EpisReportIngestionService;
import ee.tuleva.onboarding.investment.epis.EpisReportStackConfiguration;
import ee.tuleva.onboarding.investment.epis.EpisReportSummaryRepository;
import ee.tuleva.onboarding.investment.epis.PevaRavaCycleRepository;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.LoadSource;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPositionReport;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({EpisReportStackConfiguration.class, TradePrepInputs.class})
class TradePrepInputsIT {

  private static final LocalDate WEDNESDAY = LocalDate.of(2026, 11, 18);
  private static final LocalDate TUESDAY = LocalDate.of(2026, 11, 17);
  private static final Instant UPLOAD_TIME = Instant.parse("2026-11-18T08:30:00Z");
  private static final String R45_CSV =
      """
      Tehtud: 18.11.2026;;;;;
      Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
      SUB;EE3600109435;0.80000;0;1500.00;20.11.2026
      """;

  @Autowired TradePrepInputs inputs;
  @Autowired EpisReportIngestionService ingestionService;
  @Autowired SettableClock clock;
  @Autowired FundPositionRepository fundPositionRepository;
  @Autowired InvestmentReportRepository reportRepository;
  @Autowired EpisReportSummaryRepository summaryRepository;
  @Autowired PevaRavaCycleRepository cycleRepository;
  @Autowired EntityManager entityManager;

  @BeforeEach
  void startFromNoStoredReportsOrPositionsOnWednesdayMorning() {
    summaryRepository.deleteAll();
    cycleRepository.deleteAll();
    summaryRepository.flush();
    cycleRepository.flush();
    reportRepository.deleteAll();
    fundPositionRepository.deleteAll();
    reportRepository.flush();
    fundPositionRepository.flush();
    clock.fixAt(UPLOAD_TIME, ZoneId.of("Europe/Tallinn"));
  }

  @AfterEach
  void resetTheClock() {
    clock.reset();
  }

  @Test
  void anUploadedR45ShowsWhoUploadedItWhenAndTheDateItIsMadeFor() {
    ingestionService.ingestReport(R45, R45_CSV, "operator-a");
    entityManager.flush();
    entityManager.clear();

    assertThat(inputs.on(WEDNESDAY))
        .filteredOn(input -> input.name() == R45)
        .containsExactly(
            new TradePrepInput(
                R45, OK, List.of(), WEDNESDAY, LoadSource.upload("operator-a"), UPLOAD_TIME));
  }

  @Test
  void aMissingPositionReportShowsItsGateFailureForEveryFundUntilTheReportIsLoaded() {
    String missingTuesdaysReport = new MissingPositionReport(TUESDAY).slackLine();

    assertThat(inputs.on(WEDNESDAY))
        .filteredOn(input -> input.name() == POSITIONS)
        .containsExactly(
            new TradePrepInput(
                POSITIONS,
                BLOCKING,
                Stream.of(TulevaFund.values())
                    .map(
                        fund ->
                            new FundGateFailure(
                                fund,
                                InputGateFailureKind.MISSING_POSITION_REPORT,
                                missingTuesdaysReport,
                                Map.of(
                                    "reportTypes",
                                    List.of("POSITIONS"),
                                    "requiredReportDate",
                                    TUESDAY.toString())))
                    .toList(),
                null,
                null,
                null));
  }

  @Test
  void tuesdaysPositionsForEveryFundClearTheMissingPositionReport() {
    Stream.of(TulevaFund.values()).forEach(fund -> positions(fund, TUESDAY));

    assertThat(inputs.on(WEDNESDAY))
        .filteredOn(input -> input.name() == POSITIONS)
        .containsExactly(new TradePrepInput(POSITIONS, OK, List.of(), null, null, null));
  }

  private void positions(TulevaFund fund, LocalDate navDate) {
    fundPositionRepository.save(
        FundPosition.builder()
            .navDate(navDate)
            .fund(fund)
            .accountType(CASH)
            .accountName("Cash account")
            .marketValue(new BigDecimal("1000.00"))
            .currency("EUR")
            .createdAt(UPLOAD_TIME)
            .updatedAt(UPLOAD_TIME)
            .build());
  }
}
