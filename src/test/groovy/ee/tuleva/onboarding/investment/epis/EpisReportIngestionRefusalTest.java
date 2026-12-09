package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;
import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.investment.epis.parser.EpisCsvParser;
import ee.tuleva.onboarding.investment.epis.parser.R16ReportParser;
import ee.tuleva.onboarding.investment.epis.parser.R17ReportParser;
import ee.tuleva.onboarding.investment.epis.parser.R21ReportParser;
import ee.tuleva.onboarding.investment.epis.parser.R45ReportParser;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class EpisReportIngestionRefusalTest {

  private static final String R17_CSV =
      """
      Staatus;;;;Seisuga;;Valuuta;;
      Netitud;;;;01.08.2026;;EUR;;
      Väärtpaber;NAV;Toiming;PF valitseja/PIK;Hind;Osakud (teenustasuta);Osakud (teenustasuga);Summa;Summa (PF valitseja)
      """;

  private static final String R21_CSV =
      """
      Maksete kuu: 202609;;;;
      Väärtpaber;Jooksev NAV;Osakud;Summa;Valuuta
      """;

  @Mock private InvestmentReportRepository reportRepository;
  @Mock private EpisReportSummaryRepository summaryRepository;
  @Mock private PevaRavaCycleRepository cycleRepository;
  @Mock private PevaRavaPeriodService periodService;
  @Mock private R45ReportService r45ReportService;
  @Mock private ApplicationEventPublisher eventPublisher;

  private EpisReportIngestionService service;

  @BeforeEach
  void setUp() {
    EpisCsvParser csvParser = new EpisCsvParser();
    service =
        new EpisReportIngestionService(
            reportRepository,
            summaryRepository,
            cycleRepository,
            periodService,
            r45ReportService,
            new R16ReportParser(csvParser),
            new R17ReportParser(csvParser),
            new R21ReportParser(csvParser),
            new R45ReportParser(csvParser),
            eventPublisher,
            Clock.fixed(Instant.parse("2026-08-14T10:00:00Z"), ZoneId.of("Europe/Tallinn")));
    given(reportRepository.save(any())).willAnswer(returnsFirstArg());
  }

  @Test
  void anR16WithNoRecognisedFundRowsIsRefusedWithoutNamingTheRolledBackReport() {
    String csv =
        """
        Kuu: 2026 08;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE0000000000;0,80;1000,000;800,00;0;0;EUR
        """;

    assertThatThrownBy(() -> service.ingestReport(R16_FORECASTED_PAYMENTS, csv, "operator-a"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("R16 report contains no recognized fund rows");
  }

  @Test
  void anR17WithNoActivePevaRavaCycleToTieItToIsRefused() {
    assertThatThrownBy(() -> service.ingestReport(R17_PEVA, R17_CSV, "operator-a"))
        .isInstanceOf(EpisReportRefusedException.class);
  }

  @Test
  void anR21WithNoActivePevaRavaCycleToTieItToIsRefused() {
    assertThatThrownBy(() -> service.ingestReport(R21_RAVA, R21_CSV, "operator-a"))
        .isInstanceOf(EpisReportRefusedException.class);
  }
}
