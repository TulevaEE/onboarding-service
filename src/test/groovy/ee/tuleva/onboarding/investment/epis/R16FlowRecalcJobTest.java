package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.R16Phase.ACTIVE;
import static ee.tuleva.onboarding.investment.epis.R16Phase.IGNORE;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class R16FlowRecalcJobTest {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final LocalDate TODAY = LocalDate.of(2026, 6, 11);
  private static final YearMonth JUNE = YearMonth.of(2026, 6);

  private final PublicHolidays publicHolidays = mock(PublicHolidays.class);
  private final R16StatusService statusService = mock(R16StatusService.class);
  private final OperationsNotificationService notificationService =
      mock(OperationsNotificationService.class);
  private final Clock clock = Clock.fixed(TODAY.atStartOfDay(TALLINN).toInstant(), TALLINN);

  private final R16FlowRecalcJob job =
      new R16FlowRecalcJob(clock, publicHolidays, statusService, notificationService);

  @Test
  void skipsOnNonWorkingDay() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(false);

    job.run();

    verifyNoInteractions(statusService, notificationService);
  }

  @Test
  void skipsNotificationWhenNoFundHasR16Data() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.status())
        .willReturn(
            List.of(emptyStatus(TUK75), emptyStatus(TUK00), emptyStatus(TulevaFund.TUV100)));

    job.run();

    verifyNoInteractions(notificationService);
  }

  @Test
  void sendsSummaryWithPhaseOutflowAndSuppression() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.status())
        .willReturn(
            List.of(
                new R16FundStatus(
                    TUK75,
                    ACTIVE,
                    new BigDecimal("1000"),
                    new BigDecimal("500"),
                    new BigDecimal("1200.00"),
                    LocalDate.of(2026, 6, 1),
                    LocalDate.of(2026, 6, 15),
                    LocalDate.of(2026, 6, 8),
                    false),
                emptyStatus(TUK00),
                new R16FundStatus(
                    TUV100,
                    IGNORE,
                    new BigDecimal("100"),
                    new BigDecimal("0"),
                    new BigDecimal("90.00"),
                    LocalDate.of(2026, 6, 1),
                    LocalDate.of(2026, 6, 15),
                    LocalDate.of(2026, 6, 8),
                    true)));

    job.run();

    verify(notificationService)
        .sendMessage(
            "📤 R16 prognoositud pensionimaksed – 2026-06-11\n"
                + "TUK75: faas ACTIVE, väljamaks 1 200 €, tähtaeg 2026-06-15,"
                + " müügi tähtaeg 2026-06-08\n"
                + "TUV100: faas IGNORE, väljamaks 90 €, tähtaeg 2026-06-15,"
                + " müügi tähtaeg 2026-06-08 (asendatud R45-ga)",
            INVESTMENT);
  }

  @Test
  void saysThisMonthsR16IsMissingAndNamesTheNewestMonthLoadedInstead() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.missingThisMonthsR16())
        .willReturn(Optional.of(new MissingThisMonthsR16(JUNE, YearMonth.of(2026, 2))));

    job.run();

    verify(notificationService)
        .sendMessage(
            "📤 R16 prognoositud pensionimaksed – 2026-06-11\n"
                + "R16 2026-06 puudub (viimane 2026-02): lae R16 EPIS-ist",
            INVESTMENT);
  }

  @Test
  void saysThisMonthsR16IsMissingWhenNoR16WasEverLoaded() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.missingThisMonthsR16())
        .willReturn(Optional.of(new MissingThisMonthsR16(JUNE)));

    job.run();

    verify(notificationService)
        .sendMessage(
            "📤 R16 prognoositud pensionimaksed – 2026-06-11\n"
                + "R16 2026-06 puudub: lae R16 EPIS-ist",
            INVESTMENT);
  }

  @Test
  void showsTheOutflowInWholeEurosWithASpaceBetweenThousands() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.status())
        .willReturn(
            List.of(
                statusWithOutflow(TUK75, new BigDecimal("0E-8")),
                statusWithOutflow(TUK00, new BigDecimal("1234.50000000000")),
                statusWithOutflow(TUV100, new BigDecimal("1067644.26032364000"))));

    job.run();

    verify(notificationService)
        .sendMessage(
            "📤 R16 prognoositud pensionimaksed – 2026-06-11\n"
                + "TUK75: faas ACTIVE, väljamaks 0 €, tähtaeg 2026-06-15,"
                + " müügi tähtaeg 2026-06-08\n"
                + "TUK00: faas ACTIVE, väljamaks 1 235 €, tähtaeg 2026-06-15,"
                + " müügi tähtaeg 2026-06-08\n"
                + "TUV100: faas ACTIVE, väljamaks 1 067 644 €, tähtaeg 2026-06-15,"
                + " müügi tähtaeg 2026-06-08",
            INVESTMENT);
  }

  @Test
  void theMissingR16WarningStartsOnTheFirstBusinessDayOfTheMonth() {
    YearMonth november = YearMonth.of(2026, 11);
    given(statusService.missingThisMonthsR16())
        .willReturn(Optional.of(new MissingThisMonthsR16(november, YearMonth.of(2026, 10))));

    jobOn(LocalDate.of(2026, 11, 1)).run();
    verifyNoInteractions(notificationService);

    jobOn(LocalDate.of(2026, 11, 2)).run();
    verify(notificationService)
        .sendMessage(
            "📤 R16 prognoositud pensionimaksed – 2026-11-02\n"
                + "R16 2026-11 puudub (viimane 2026-10): lae R16 EPIS-ist",
            INVESTMENT);
  }

  @Test
  void runsOnRequestedEvent() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(false);

    job.onR16FlowRecalcRequested();

    verifyNoInteractions(statusService, notificationService);
  }

  private R16FlowRecalcJob jobOn(LocalDate day) {
    return new R16FlowRecalcJob(
        Clock.fixed(day.atTime(17, 30).atZone(TALLINN).toInstant(), TALLINN),
        new PublicHolidays(),
        statusService,
        notificationService);
  }

  private static R16FundStatus statusWithOutflow(TulevaFund fund, BigDecimal outflowEur) {
    return new R16FundStatus(
        fund,
        ACTIVE,
        new BigDecimal("1000"),
        ZERO,
        outflowEur,
        LocalDate.of(2026, 6, 1),
        LocalDate.of(2026, 6, 15),
        LocalDate.of(2026, 6, 8),
        false);
  }

  private static R16FundStatus emptyStatus(TulevaFund fund) {
    return new R16FundStatus(fund, IGNORE, null, null, null, null, null, null, false);
  }
}
