package ee.tuleva.onboarding.savings.fund.issuing;

import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RESERVED;
import static ee.tuleva.onboarding.savings.SavingFundPaymentFixture.aPayment;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;
import static java.time.DayOfWeek.*;
import static java.time.ZoneOffset.UTC;
import static java.time.temporal.ChronoUnit.DAYS;
import static java.time.temporal.ChronoUnit.HOURS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.savings.FundNavProvider;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import ee.tuleva.onboarding.savings.fund.SavingFundPaymentRepository;
import ee.tuleva.onboarding.savings.fund.notification.IssuingCompletedEvent;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class IssuingJobTest {

  private IssuerService issuerService;
  private SavingFundPaymentRepository paymentRepository;
  private FundNavProvider navProvider;
  private ApplicationEventPublisher eventPublisher;
  private PaymentCheckService paymentCheckService;
  private static final BigDecimal nav = ONE;

  @BeforeEach
  void setUp() {
    paymentRepository = mock(SavingFundPaymentRepository.class);
    issuerService = mock(IssuerService.class);
    navProvider = mock(FundNavProvider.class);
    eventPublisher = mock(ApplicationEventPublisher.class);
    paymentCheckService = mock(PaymentCheckService.class);
    lenient().when(navProvider.getVerifiedNavForIssuingAndRedeeming(any(), any())).thenReturn(nav);
    lenient()
        .when(issuerService.processPayment(any(), any(), any()))
        .thenReturn(new IssuingResult(ZERO, ZERO));
  }

  private IssuingJob createIssuingJob(Instant now) {
    var clock = Clock.fixed(now, UTC);
    return new IssuingJob(
        clock, issuerService, paymentRepository, navProvider, paymentCheckService, eventPublisher);
  }

  private boolean isReservedDateWorkingDay(SavingFundPayment payment) {
    var paymentReservedDate =
        LocalDate.ofInstant(payment.getReceivedBefore(), ZoneId.of("Europe/Tallinn"));
    return new PublicHolidays().isWorkingDay(paymentReservedDate);
  }

  private DayOfWeek getDayOfWeekOfReservedDay(SavingFundPayment payment) {
    var paymentReservedDate =
        LocalDate.ofInstant(payment.getReceivedBefore(), ZoneId.of("Europe/Tallinn"));
    return paymentReservedDate.getDayOfWeek();
  }

  @Test
  void runJob_whileTheDealingDaysNavIsHeldForReview_issuesNothingAndThrowsNothing() {
    var now = Instant.parse("2025-01-15T14:01:00Z");
    var dealingDay = LocalDate.of(2025, 1, 14);
    var payment =
        aPayment().receivedBefore(now.minus(1, DAYS).minus(4, HOURS)).status(RESERVED).build();
    given(paymentRepository.findPaymentsWithStatus(RESERVED)).willReturn(List.of(payment));
    given(
            navProvider.findDealingDayWaitingForTheRelease(
                TKF100, dealingDay, List.of(payment.getReceivedBefore())))
        .willReturn(Optional.of(dealingDay));

    createIssuingJob(now).runJob();

    verify(navProvider, never()).getVerifiedNavForIssuingAndRedeeming(any(), any());
    verifyNoInteractions(issuerService, eventPublisher);
  }

  @Test
  void
      runJob_whileAnOlderPaymentsOwnDealingDayIsStillHeld_issuesNothingAndRecordsNoWrongNavFinding() {
    var now = Instant.parse("2025-01-15T14:02:00Z");
    var dealingDay = LocalDate.of(2025, 1, 14);
    var heldMonday = LocalDate.of(2025, 1, 13);
    var mondayPayment =
        aPayment().receivedBefore(now.minus(2, DAYS).minus(4, HOURS)).status(RESERVED).build();
    given(paymentRepository.findPaymentsWithStatus(RESERVED)).willReturn(List.of(mondayPayment));
    given(
            navProvider.findDealingDayWaitingForTheRelease(
                TKF100, dealingDay, List.of(mondayPayment.getReceivedBefore())))
        .willReturn(Optional.of(heldMonday));

    createIssuingJob(now).runJob();

    verify(navProvider, never()).getVerifiedNavForIssuingAndRedeeming(any(), any());
    verifyNoInteractions(issuerService, eventPublisher, paymentCheckService);
  }

  @Test
  void runJob_onceTheHeldNavIsReleased_issuesAtIt() {
    var now = Instant.parse("2025-01-15T14:02:00Z");
    var dealingDay = LocalDate.of(2025, 1, 14);
    var payment =
        aPayment().receivedBefore(now.minus(1, DAYS).minus(4, HOURS)).status(RESERVED).build();
    given(paymentRepository.findPaymentsWithStatus(RESERVED)).willReturn(List.of(payment));
    given(
            navProvider.findDealingDayWaitingForTheRelease(
                TKF100, dealingDay, List.of(payment.getReceivedBefore())))
        .willReturn(Optional.empty());

    createIssuingJob(now).runJob();

    verify(issuerService).processPayment(payment, nav, dealingDay);
  }

  @Test
  void processesPaymentsFromYesterdayBeforeCutoff_ignoresFromToday() {
    var now = Instant.parse("2025-01-03T14:00:00Z");
    var issuingJob = createIssuingJob(now);

    var reservedPaymentFromYesterday =
        aPayment().receivedBefore(now.minus(2, DAYS).minus(4, HOURS)).status(RESERVED).build();

    var reservedPaymentToday =
        aPayment().receivedBefore(now.minus(2, HOURS)).status(RESERVED).build();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(List.of(reservedPaymentToday, reservedPaymentFromYesterday));

    issuingJob.runJob();

    verify(issuerService, times(1))
        .processPayment(eq(reservedPaymentFromYesterday), eq(nav), any());
    verify(issuerService, never()).processPayment(eq(reservedPaymentToday), eq(nav), any());
  }

  @Test
  void before16_onlyIncludesPaymentsFromTwoWorkingDaysBefore() {
    var now = Instant.parse("2025-01-10T12:00:00Z");
    var issuingJob = createIssuingJob(now);

    var paymentFromTwoDaysBefore =
        aPayment().receivedBefore(now.minus(2, DAYS).minus(4, HOURS)).status(RESERVED).build();

    var paymentFromTwoDaysBeforeButAfterCutoff =
        aPayment().receivedBefore(now.minus(2, DAYS).plus(4, HOURS)).status(RESERVED).build();

    var paymentFromYesterday =
        aPayment().receivedBefore(now.minus(1, DAYS)).status(RESERVED).build();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(
            List.of(
                paymentFromTwoDaysBefore,
                paymentFromYesterday,
                paymentFromTwoDaysBeforeButAfterCutoff));

    issuingJob.runJob();

    verify(issuerService, times(1)).processPayment(eq(paymentFromTwoDaysBefore), eq(nav), any());
    verify(issuerService, never()).processPayment(eq(paymentFromYesterday), eq(nav), any());
    verify(issuerService, never())
        .processPayment(eq(paymentFromTwoDaysBeforeButAfterCutoff), eq(nav), any());
  }

  @Test
  void onWeekend_onlyIncludesPaymentsFromTwoWorkingDaysBefore() {
    var now = Instant.parse("2025-01-12T14:00:00Z");
    var issuingJob = createIssuingJob(now);

    var paymentFromTwoDaysBefore =
        aPayment().receivedBefore(now.minus(4, DAYS).minus(4, HOURS)).status(RESERVED).build();

    var paymentFromTwoDaysBeforeButAfterCutoff =
        aPayment().receivedBefore(now.minus(3, DAYS).plus(4, HOURS)).status(RESERVED).build();

    var paymentFromYesterday =
        aPayment().receivedBefore(now.minus(1, DAYS)).status(RESERVED).build();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(
            List.of(
                paymentFromTwoDaysBefore,
                paymentFromTwoDaysBeforeButAfterCutoff,
                paymentFromYesterday));

    issuingJob.runJob();

    verify(issuerService, times(1)).processPayment(eq(paymentFromTwoDaysBefore), eq(nav), any());
    verify(issuerService, never()).processPayment(eq(paymentFromYesterday), eq(nav), any());
    verify(issuerService, never())
        .processPayment(eq(paymentFromTwoDaysBeforeButAfterCutoff), eq(nav), any());
  }

  @Test
  void processesPaymentsBeforeCutoff_ignoresAfterCutoff() {
    var now = Instant.parse("2025-01-03T14:00:00Z");
    var issuingJob = createIssuingJob(now);

    var paymentFromYesterday =
        aPayment().receivedBefore(now.minus(1, DAYS).minus(4, HOURS)).status(RESERVED).build();

    var paymentAfterCutoff =
        aPayment().receivedBefore(now.minus(1, DAYS).plus(2, HOURS)).status(RESERVED).build();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(List.of(paymentAfterCutoff, paymentFromYesterday));

    issuingJob.runJob();

    verify(issuerService, times(1)).processPayment(eq(paymentFromYesterday), eq(nav), any());
    verify(issuerService, never()).processPayment(eq(paymentAfterCutoff), eq(nav), any());
  }

  @Test
  void onMonday_doesNotProcessWeekendPayments() {
    var now = Instant.parse("2025-01-06T14:00:00Z");
    var issuingJob = createIssuingJob(now);

    var paymentFromWeekend =
        aPayment().receivedBefore(now.minus(1, DAYS).minus(4, HOURS)).status(RESERVED).build();

    var paymentMadeOnFriday =
        aPayment().receivedBefore(now.minus(3, DAYS).minus(2, HOURS)).status(RESERVED).build();

    assertThat(getDayOfWeekOfReservedDay(paymentMadeOnFriday)).isEqualTo(FRIDAY);
    assertThat(getDayOfWeekOfReservedDay(paymentFromWeekend)).isEqualTo(SUNDAY);

    assertThat(isReservedDateWorkingDay(paymentFromWeekend)).isFalse();
    assertThat(isReservedDateWorkingDay(paymentMadeOnFriday)).isTrue();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(List.of(paymentMadeOnFriday, paymentFromWeekend));

    issuingJob.runJob();

    verify(issuerService, times(1)).processPayment(eq(paymentMadeOnFriday), eq(nav), any());
    verify(issuerService, never()).processPayment(eq(paymentFromWeekend), eq(nav), any());
  }

  @Test
  void afterHolidays_processesBeforeHolidays_ignoresPublicHoliday() {
    var now = Instant.parse("2024-12-27T14:00:00Z");
    var issuingJob = createIssuingJob(now);

    var paymentFromMondayBeforeChristmas =
        aPayment().receivedBefore(now.minus(4, DAYS).minus(2, HOURS)).status(RESERVED).build();

    var paymentMadeOnPublicHoliday =
        aPayment().receivedBefore(now.minus(2, DAYS).minus(5, HOURS)).status(RESERVED).build();

    assertThat(getDayOfWeekOfReservedDay(paymentFromMondayBeforeChristmas)).isEqualTo(MONDAY);
    assertThat(getDayOfWeekOfReservedDay(paymentMadeOnPublicHoliday)).isEqualTo(WEDNESDAY);

    assertThat(isReservedDateWorkingDay(paymentFromMondayBeforeChristmas)).isTrue();
    assertThat(isReservedDateWorkingDay(paymentMadeOnPublicHoliday)).isFalse();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(List.of(paymentFromMondayBeforeChristmas, paymentMadeOnPublicHoliday));

    issuingJob.runJob();

    verify(issuerService, times(1))
        .processPayment(eq(paymentFromMondayBeforeChristmas), eq(nav), any());
    verify(issuerService, never()).processPayment(eq(paymentMadeOnPublicHoliday), eq(nav), any());
  }

  @Test
  void atMidnightTallinnOnMonday_usesBeforeCutoffBranch() {
    var issuingJob = createIssuingJob(Instant.parse("2025-01-12T22:00:00Z"));

    var paymentBeforeThursdayCutoff =
        aPayment().receivedBefore(Instant.parse("2025-01-09T13:00:00Z")).status(RESERVED).build();

    var paymentAfterThursdayCutoff =
        aPayment().receivedBefore(Instant.parse("2025-01-09T15:00:00Z")).status(RESERVED).build();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(List.of(paymentBeforeThursdayCutoff, paymentAfterThursdayCutoff));

    issuingJob.runJob();

    verify(issuerService, times(1)).processPayment(eq(paymentBeforeThursdayCutoff), eq(nav), any());
    verify(issuerService, never()).processPayment(eq(paymentAfterThursdayCutoff), eq(nav), any());
  }

  @Test
  void atMidnightTallinnOnMondayDuringSummerDst_usesBeforeCutoffBranch() {
    var issuingJob = createIssuingJob(Instant.parse("2025-07-13T21:00:00Z"));

    var paymentBeforeThursdayCutoff =
        aPayment().receivedBefore(Instant.parse("2025-07-10T12:00:00Z")).status(RESERVED).build();

    var paymentAfterThursdayCutoff =
        aPayment().receivedBefore(Instant.parse("2025-07-10T14:00:00Z")).status(RESERVED).build();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(List.of(paymentBeforeThursdayCutoff, paymentAfterThursdayCutoff));

    issuingJob.runJob();

    verify(issuerService, times(1)).processPayment(eq(paymentBeforeThursdayCutoff), eq(nav), any());
    verify(issuerService, never()).processPayment(eq(paymentAfterThursdayCutoff), eq(nav), any());
  }

  @Test
  void fridayNightInTallinn_usesSameCutoffAsFridayAfterCutoff() {
    var issuingJob = createIssuingJob(Instant.parse("2025-01-10T22:00:00Z"));

    var paymentBeforeThursdayCutoff =
        aPayment().receivedBefore(Instant.parse("2025-01-09T13:00:00Z")).status(RESERVED).build();

    var paymentAfterThursdayCutoff =
        aPayment().receivedBefore(Instant.parse("2025-01-09T15:00:00Z")).status(RESERVED).build();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(List.of(paymentBeforeThursdayCutoff, paymentAfterThursdayCutoff));

    issuingJob.runJob();

    verify(issuerService, times(1)).processPayment(eq(paymentBeforeThursdayCutoff), eq(nav), any());
    verify(issuerService, never()).processPayment(eq(paymentAfterThursdayCutoff), eq(nav), any());
  }

  @Test
  void midweekMidnightTallinn_usesBeforeCutoffBranch() {
    var issuingJob = createIssuingJob(Instant.parse("2025-01-08T22:00:00Z"));

    var paymentBeforeTuesdayCutoff =
        aPayment().receivedBefore(Instant.parse("2025-01-07T13:00:00Z")).status(RESERVED).build();

    var paymentAfterTuesdayCutoff =
        aPayment().receivedBefore(Instant.parse("2025-01-07T15:00:00Z")).status(RESERVED).build();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(List.of(paymentBeforeTuesdayCutoff, paymentAfterTuesdayCutoff));

    issuingJob.runJob();

    verify(issuerService, times(1)).processPayment(eq(paymentBeforeTuesdayCutoff), eq(nav), any());
    verify(issuerService, never()).processPayment(eq(paymentAfterTuesdayCutoff), eq(nav), any());
  }

  @Test
  void skipsNavFetchWhenNoPaymentsToProcess() {
    var issuingJob = createIssuingJob(Instant.parse("2025-01-03T14:00:00Z"));

    when(paymentRepository.findPaymentsWithStatus(RESERVED)).thenReturn(List.of());

    issuingJob.runJob();

    verify(navProvider, never()).getVerifiedNavForIssuingAndRedeeming(any(), any());
    verifyNoInteractions(issuerService);
  }

  @Test
  void beforeCutoff_issuesAtTheNavOfTheSecondToLastWorkingDay() {
    var now = Instant.parse("2025-01-15T12:00:00Z"); // 14:00 Tallinn time (before cutoff)
    var issuingJob = createIssuingJob(now);

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(
            List.of(
                aPayment()
                    .receivedBefore(Instant.parse("2025-01-13T10:00:00Z"))
                    .status(RESERVED)
                    .build()));

    issuingJob.runJob();

    verify(navProvider).getVerifiedNavForIssuingAndRedeeming(TKF100, LocalDate.of(2025, 1, 13));
    verify(issuerService).processPayment(any(), eq(nav), eq(LocalDate.of(2025, 1, 13)));
  }

  @Test
  void afterCutoff_issuesAtTheNavOfTheLastWorkingDay() {
    var now = Instant.parse("2025-01-15T15:00:00Z"); // 17:00 Tallinn time (after cutoff)
    var issuingJob = createIssuingJob(now);

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(
            List.of(
                aPayment()
                    .receivedBefore(Instant.parse("2025-01-14T10:00:00Z"))
                    .status(RESERVED)
                    .build()));

    issuingJob.runJob();

    verify(navProvider).getVerifiedNavForIssuingAndRedeeming(TKF100, LocalDate.of(2025, 1, 14));
    verify(issuerService).processPayment(any(), eq(nav), eq(LocalDate.of(2025, 1, 14)));
  }

  @Test
  void publishesIssuingCompletedEvent() {
    var issuingJob = createIssuingJob(Instant.parse("2025-01-03T14:00:00Z"));

    var nav = new BigDecimal("9.9918");
    when(navProvider.getVerifiedNavForIssuingAndRedeeming(any(), any())).thenReturn(nav);

    var payment1 =
        aPayment()
            .receivedBefore(Instant.parse("2025-01-02T10:00:00Z"))
            .amount(new BigDecimal("500.00"))
            .status(RESERVED)
            .build();
    var payment2 =
        aPayment()
            .receivedBefore(Instant.parse("2025-01-02T11:00:00Z"))
            .amount(new BigDecimal("1000.00"))
            .status(RESERVED)
            .build();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(List.of(payment1, payment2));
    when(issuerService.processPayment(eq(payment1), eq(nav), any()))
        .thenReturn(new IssuingResult(new BigDecimal("500.00"), new BigDecimal("50.04100")));
    when(issuerService.processPayment(eq(payment2), eq(nav), any()))
        .thenReturn(new IssuingResult(new BigDecimal("1000.00"), new BigDecimal("100.08201")));

    issuingJob.runJob();

    verify(eventPublisher)
        .publishEvent(
            new IssuingCompletedEvent(
                2, new BigDecimal("1500.00"), new BigDecimal("150.12301"), nav));
  }

  @Test
  void logsErrorWhenPaymentIsOlderThanPreviousCutoff() {
    // Friday Jan 10, 2025 at 18:00 EET (16:00 UTC) - after cutoff on working day
    // Current cutoff = Thu Jan 9 at 16:00 EET = 14:00 UTC
    // Previous cutoff = Wed Jan 8 at 16:00 EET = 14:00 UTC
    var now = Instant.parse("2025-01-10T16:00:00Z");
    var issuingJob = createIssuingJob(now);

    var oldPayment =
        aPayment().receivedBefore(Instant.parse("2025-01-07T10:00:00Z")).status(RESERVED).build();

    var normalPayment =
        aPayment().receivedBefore(Instant.parse("2025-01-09T10:00:00Z")).status(RESERVED).build();

    when(paymentRepository.findPaymentsWithStatus(RESERVED))
        .thenReturn(List.of(oldPayment, normalPayment));

    var logAppender = new ListAppender<ILoggingEvent>();
    var logger = (Logger) LoggerFactory.getLogger(IssuingJob.class);
    logAppender.start();
    logger.addAppender(logAppender);

    issuingJob.runJob();

    logger.detachAppender(logAppender);

    assertThat(logAppender.list).filteredOn(event -> event.getLevel() == Level.ERROR).hasSize(1);
  }
}
