package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.R16BufferCover.Missing.NO_FUND_LIMIT;
import static ee.tuleva.onboarding.investment.epis.R16BufferCover.Missing.NO_RESERVE_SOFT;
import static ee.tuleva.onboarding.investment.epis.R16Phase.ACTIVE;
import static ee.tuleva.onboarding.investment.epis.R16Phase.BUFFERED;
import static ee.tuleva.onboarding.investment.epis.R16Phase.IGNORE;
import static ee.tuleva.onboarding.investment.epis.R16Phase.VISIBLE;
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
import ee.tuleva.onboarding.investment.epis.R16BufferCover.FitsTheBuffer;
import ee.tuleva.onboarding.investment.epis.R16BufferCover.NotComparable;
import ee.tuleva.onboarding.investment.epis.R16BufferCover.OverTheBuffer;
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
  private final R16BufferCheck bufferCheck = mock(R16BufferCheck.class);
  private final Clock clock = Clock.fixed(TODAY.atStartOfDay(TALLINN).toInstant(), TALLINN);

  private final R16FlowRecalcJob job =
      new R16FlowRecalcJob(clock, publicHolidays, statusService, bufferCheck, notificationService);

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
  void staysSilentWhenEveryPayoutFitsInItsFundsCashBuffer() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.status())
        .willReturn(List.of(status(TUK75, VISIBLE, "1200.00"), status(TUK00, VISIBLE, "90.00")));
    given(bufferCheck.cover(TUK75, new BigDecimal("1200.00"), TODAY))
        .willReturn(new FitsTheBuffer());
    given(bufferCheck.cover(TUK00, new BigDecimal("90.00"), TODAY)).willReturn(new FitsTheBuffer());

    job.run();

    verifyNoInteractions(notificationService);
  }

  @Test
  void warnsOnlyAboutFundsWhosePayoutGoesBelowTheHardReserve() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.status())
        .willReturn(
            List.of(
                status(TUK75, VISIBLE, "67644.26032364000"),
                status(TUK00, VISIBLE, "12187.69"),
                status(TUV100, VISIBLE, "27011.19")));
    given(bufferCheck.cover(TUK75, new BigDecimal("67644.26032364000"), TODAY))
        .willReturn(
            new OverTheBuffer(
                new BigDecimal("17644.26032364000"),
                new R16BufferRoom(new BigDecimal("80000.00"), new BigDecimal("30000.00"))));
    given(bufferCheck.cover(TUK00, new BigDecimal("12187.69"), TODAY))
        .willReturn(new FitsTheBuffer());
    given(bufferCheck.cover(TUV100, new BigDecimal("27011.19"), TODAY))
        .willReturn(
            new OverTheBuffer(
                new BigDecimal("27011.19"), new R16BufferRoom(new BigDecimal("80000.00"), null)));

    job.run();

    verify(notificationService)
        .sendMessage(
            "📤 R16 prognoositud pensionimaksed – 2026-06-11\n"
                + "TUK75: väljamaks 67 644 € (tähtaeg 2026-06-15, müügi tähtaeg 2026-06-08)"
                + " on 17 644 € üle puhvri (reserve_soft − reserve_hard 50 000 €)\n"
                + "TUV100: väljamaks 27 011 € (tähtaeg 2026-06-15, müügi tähtaeg 2026-06-08)"
                + " on 27 011 € üle puhvri (reserve_hard puudub)",
            INVESTMENT);
  }

  @Test
  void saysWhenAPayoutCouldNotBeComparedWithTheBuffer() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.status())
        .willReturn(
            List.of(
                status(TUV100, VISIBLE, "67644.26"),
                status(TUK75, VISIBLE, "1234.50"),
                status(TUK00, VISIBLE, "90")));
    given(bufferCheck.cover(TUK75, new BigDecimal("1234.50"), TODAY))
        .willReturn(new NotComparable(NO_FUND_LIMIT));
    given(bufferCheck.cover(TUK00, new BigDecimal("90"), TODAY))
        .willReturn(new NotComparable(NO_RESERVE_SOFT));
    given(bufferCheck.cover(TUV100, new BigDecimal("67644.26"), TODAY))
        .willThrow(new IllegalStateException("database unavailable"));

    job.run();

    verify(notificationService)
        .sendMessage(
            "📤 R16 prognoositud pensionimaksed – 2026-06-11\n"
                + "TUV100: väljamaks 67 644 € (tähtaeg 2026-06-15, müügi tähtaeg 2026-06-08),"
                + " puhvriga ei saa võrrelda: kontroll ebaõnnestus\n"
                + "TUK75: väljamaks 1 235 € (tähtaeg 2026-06-15, müügi tähtaeg 2026-06-08),"
                + " puhvriga ei saa võrrelda: fondi limiidid puuduvad\n"
                + "TUK00: väljamaks 90 € (tähtaeg 2026-06-15, müügi tähtaeg 2026-06-08),"
                + " puhvriga ei saa võrrelda: reserve_soft puudub",
            INVESTMENT);
  }

  @Test
  void checksOnlyPayoutsBeforeTheirSellByDateBecauseTradePrepReservesFromThen() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.status())
        .willReturn(
            List.of(
                status(TUK75, ACTIVE, "1200.00"),
                status(TUK00, BUFFERED, "1200.00"),
                status(TUV100, IGNORE, "90.00")));

    job.run();

    verifyNoInteractions(bufferCheck, notificationService);
  }

  @Test
  void doesNotCheckAZeroPayout() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.status()).willReturn(List.of(status(TUK75, VISIBLE, "0E-8")));

    job.run();

    verifyNoInteractions(bufferCheck, notificationService);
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
  void saysTheCheckCouldNotRunWhenThePayoutsCannotBeRead() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.status()).willThrow(new IllegalStateException("NAV not found"));

    job.run();

    verify(notificationService)
        .sendMessage(
            "📤 R16 prognoositud pensionimaksed – 2026-06-11\n"
                + "R16 kontroll ebaõnnestus: vaata logi",
            INVESTMENT);
  }

  @Test
  void saysTheCheckCouldNotRunWhenItCannotTellWhetherThisMonthsR16IsLoaded() {
    given(publicHolidays.isWorkingDay(TODAY)).willReturn(true);
    given(statusService.missingThisMonthsR16())
        .willThrow(new IllegalStateException("database unavailable"));

    job.run();

    verify(notificationService)
        .sendMessage(
            "📤 R16 prognoositud pensionimaksed – 2026-06-11\n"
                + "R16 kontroll ebaõnnestus: vaata logi",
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
        bufferCheck,
        notificationService);
  }

  private static R16FundStatus status(TulevaFund fund, R16Phase phase, String outflowEur) {
    return new R16FundStatus(
        fund,
        phase,
        new BigDecimal("1000"),
        ZERO,
        new BigDecimal(outflowEur),
        LocalDate.of(2026, 6, 1),
        LocalDate.of(2026, 6, 15),
        LocalDate.of(2026, 6, 8),
        phase == IGNORE);
  }

  private static R16FundStatus emptyStatus(TulevaFund fund) {
    return new R16FundStatus(fund, IGNORE, null, null, null, null, null, null, false);
  }
}
