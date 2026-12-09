package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;
import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R45;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.DataDate;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.DataDateInCycle;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.PaymentMonth;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.TiedToCycle;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import(EpisReportStackConfiguration.class)
class EpisReportIngestionPeriodTest {

  private static final String OPERATOR = "operator-a";

  @Autowired private EpisReportIngestionService service;
  @Autowired private SettableClock clock;

  @BeforeEach
  void fixTheClock() {
    clock.fixAt(Instant.parse("2026-08-14T10:00:00Z"), ZoneId.of("Europe/Tallinn"));
  }

  @AfterEach
  void resetTheClock() {
    clock.reset();
  }

  @Test
  void anR45UploadNamesItsTehtudDateAsThePeriodItWasLoadedUnder() {
    String csv =
        """
        Tehtud: 14.08.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;18.08.2026
        """;

    EpisReportIngestionResult result = service.ingestReport(R45, csv, OPERATOR);

    assertThat(result.period()).isEqualTo(new DataDate(LocalDate.of(2026, 8, 14)));
  }

  @Test
  void anR17UploadNamesItsSeisugaDateAndThePevaRavaCycleAsThePeriodItWasLoadedUnder() {
    String csv =
        """
        Staatus;;;;Seisuga;;Valuuta;;
        Netitud;;;;01.08.2026;;EUR;;
        Väärtpaber;NAV;Toiming;PF valitseja/PIK;Hind;Osakud (teenustasuta);Osakud (teenustasuga);Summa;Summa (PF valitseja)
        Tuleva Maailma Aktsiate Pensionifond;0.80;Tagasivõtt;PIK;0.80;40.000;60.000;80.00;0.00
        """;

    EpisReportIngestionResult result = service.ingestReport(R17_PEVA, csv, OPERATOR);

    assertThat(result.period())
        .isEqualTo(
            new DataDateInCycle(
                LocalDate.of(2026, 8, 1),
                new PevaRavaCycle(LocalDate.of(2026, 7, 31), LocalDate.of(2026, 9, 1))));
  }

  @Test
  void anR16UploadNamesItsPaymentMonthAsThePeriodItWasLoadedUnder() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 10;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;1000,000;800,00;0;0;EUR
        """;

    EpisReportIngestionResult result = service.ingestReport(R16_FORECASTED_PAYMENTS, csv, OPERATOR);

    assertThat(result.period()).isEqualTo(new PaymentMonth(YearMonth.of(2026, 10)));
  }

  @Test
  void anR21UploadNamesThePevaRavaCycleItWasTiedToAsThePeriodItWasLoadedUnder() {
    String csv =
        """
        Maksete kuu: 202609;;;;
        Väärtpaber;Jooksev NAV;Osakud;Summa;Valuuta
        Tuleva Maailma Aktsiate Pensionifond;0,80;150,000;120,00;EUR
        """;

    EpisReportIngestionResult result = service.ingestReport(R21_RAVA, csv, OPERATOR);

    assertThat(result.period())
        .isEqualTo(
            new TiedToCycle(
                new PevaRavaCycle(LocalDate.of(2026, 7, 31), LocalDate.of(2026, 9, 1))));
  }
}
