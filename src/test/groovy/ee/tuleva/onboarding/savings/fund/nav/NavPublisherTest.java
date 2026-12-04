package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.SAVINGS;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.util.Comparator.comparing;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueQueries;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueWriter;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(MockitoExtension.class)
class NavPublisherTest {

  @Mock private FundValueWriter fundValueWriter;
  @Mock private FundValueQueries fundValueQueries;
  @Mock private NavReportMapper navReportMapper;
  @Mock private NavReportRepository navReportRepository;
  @Mock private NavReportEmailSender navReportEmailSender;
  @Mock private NavNotifier navNotifier;
  @Mock private OperationsNotificationService notificationService;
  @Mock private NavPublicationGate trackingDifferenceGate;
  @Mock private PipelineTracker pipelineTracker;

  private final TransactionOperations transactionOperations =
      TransactionOperations.withoutTransaction();

  private NavPublisher navPublisher;

  @BeforeEach
  void setUp() {
    navPublisher =
        new NavPublisher(
            new SavingsFundPublicNav(fundValueWriter, fundValueQueries),
            navReportMapper,
            navReportRepository,
            navReportEmailSender,
            navNotifier,
            notificationService,
            trackingDifferenceGate,
            pipelineTracker,
            transactionOperations);
  }

  @Test
  void publish_savesNavAndAumWithPositionReportDate() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    Instant calcTime = Instant.parse("2025-01-15T14:00:00Z");

    var result = buildResult(TKF100, today, yesterday, calcTime);

    var reportRow = NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build();
    when(navReportMapper.map(result)).thenReturn(List.of(reportRow));
    when(navReportEmailSender.send(any(), eq(result))).thenReturn(true);

    navPublisher.publish(result);

    ArgumentCaptor<FundValue> captor = forClass(FundValue.class);
    verify(fundValueWriter, times(2)).save(captor.capture());

    var savedValues = captor.getAllValues();

    var navValue = savedValues.get(0);
    assertThat(navValue.key()).isEqualTo("EE0000003283");
    assertThat(navValue.date()).isEqualTo(yesterday);
    assertThat(navValue.value()).isEqualByComparingTo("9.69941");
    assertThat(navValue.provider()).isEqualTo("TULEVA");
    assertThat(navValue.updatedAt()).isEqualTo(calcTime);

    var aumValue = savedValues.get(1);
    assertThat(aumValue.key()).isEqualTo("AUM_EE0000003283");
    assertThat(aumValue.date()).isEqualTo(yesterday);
    assertThat(aumValue.value()).isEqualByComparingTo("969941.07");
    assertThat(aumValue.provider()).isEqualTo("TULEVA");
    assertThat(aumValue.updatedAt()).isEqualTo(calcTime);

    verify(navNotifier).notify(result);
    verify(navReportMapper).map(result);
    verify(navReportRepository).replaceByNavDateAndFundCode(eq(yesterday), eq("TKF100"), any());

    assertThat(reportRow.getCalculationId()).isNotNull();
    verify(navReportRepository).markAsPublished(reportRow.getCalculationId());
  }

  @Test
  void publish_doesNotMarkAsPublished_whenEmailFails() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    Instant calcTime = Instant.parse("2025-01-15T14:00:00Z");

    var result = buildResult(TKF100, today, yesterday, calcTime);

    var reportRow = NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build();
    when(navReportMapper.map(result)).thenReturn(List.of(reportRow));
    when(navReportEmailSender.send(any(), eq(result))).thenReturn(false);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.NOT_SENT);

    verify(navReportRepository, never()).markAsPublished(any(UUID.class));
    verify(notificationService).sendMessage(any(String.class), eq(SAVINGS));
    verify(navNotifier).notify(result);
  }

  @Test
  void publish_sendsSlackAlert_whenEmailSenderThrowsException() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    Instant calcTime = Instant.parse("2025-01-15T14:00:00Z");

    var result = buildResult(TKF100, today, yesterday, calcTime);

    var reportRow = NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build();
    when(navReportMapper.map(result)).thenReturn(List.of(reportRow));
    doThrow(new RuntimeException("Unexpected error"))
        .when(navReportEmailSender)
        .send(any(), eq(result));

    navPublisher.publish(result);

    verify(navReportRepository, never()).markAsPublished(any(UUID.class));
    verify(notificationService).sendMessage(any(String.class), eq(SAVINGS));
    verify(navNotifier).notify(result);
  }

  @Test
  void publish_onlyNotifiesForPensionFund() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    Instant calcTime = Instant.parse("2025-01-15T14:00:00Z");

    var result =
        NavCalculationResult.builder()
            .fund(TUK75)
            .calculationDate(today)
            .securitiesValue(new BigDecimal("900000000.00"))
            .cashPosition(new BigDecimal("50000000.00"))
            .receivables(BigDecimal.ZERO)
            .pendingSubscriptions(BigDecimal.ZERO)
            .pendingRedemptions(BigDecimal.ZERO)
            .managementFeeAccrual(BigDecimal.ZERO)
            .depotFeeAccrual(BigDecimal.ZERO)
            .payables(BigDecimal.ZERO)
            .blackrockAdjustment(BigDecimal.ZERO)
            .aum(new BigDecimal("950000000.00"))
            .unitsOutstanding(new BigDecimal("100000000.00000"))
            .navPerUnit(new BigDecimal("9.50000"))
            .positionReportDate(today)
            .priceDate(today)
            .calculatedAt(calcTime)
            .securitiesDetail(List.of())
            .build();

    var reportRow = NavReportRow.builder().navDate(today).fundCode("TUK75").build();
    when(navReportMapper.map(result)).thenReturn(List.of(reportRow));
    when(navReportEmailSender.send(any(), eq(result))).thenReturn(true);

    navPublisher.publish(result);

    verifyNoInteractions(fundValueWriter);
    verify(navNotifier).notify(result);
    verify(navReportEmailSender).send(any(), eq(result));
  }

  @Test
  void publish_writesNoPublicNavAndSendsNothing_whenReportPersistFails() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    Instant calcTime = Instant.parse("2025-01-15T14:00:00Z");

    var result =
        NavCalculationResult.builder()
            .fund(TKF100)
            .calculationDate(today)
            .securitiesValue(new BigDecimal("900000.00"))
            .cashPosition(new BigDecimal("50000.00"))
            .receivables(BigDecimal.ZERO)
            .pendingSubscriptions(BigDecimal.ZERO)
            .pendingRedemptions(BigDecimal.ZERO)
            .managementFeeAccrual(BigDecimal.ZERO)
            .depotFeeAccrual(BigDecimal.ZERO)
            .payables(BigDecimal.ZERO)
            .blackrockAdjustment(BigDecimal.ZERO)
            .aum(new BigDecimal("950000.00"))
            .unitsOutstanding(new BigDecimal("100000.00000"))
            .navPerUnit(new BigDecimal("9.50000"))
            .positionReportDate(today)
            .priceDate(today)
            .calculatedAt(calcTime)
            .securitiesDetail(List.of())
            .build();

    var reportRow = NavReportRow.builder().navDate(today).fundCode("TKF100").build();
    when(navReportMapper.map(result)).thenReturn(List.of(reportRow));
    doThrow(new DataIntegrityViolationException("null value in column created_at"))
        .when(navReportRepository)
        .replaceByNavDateAndFundCode(any(), any(), any());

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.NOT_SENT);

    verifyNoInteractions(fundValueWriter);
    verifyNoInteractions(navReportEmailSender);
    verify(navReportRepository, never()).markAsPublished(any(UUID.class));
    verify(notificationService).sendMessage(contains("has no rows"), eq(SAVINGS));
    verify(navNotifier).notify(result);
  }

  @Test
  void publish_routesToInternalReviewAndLeavesItUnpublished_whenTdGateBlocks() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    Instant calcTime = Instant.parse("2025-01-15T14:00:00Z");

    var result = buildResult(TKF100, today, yesterday, calcTime);

    var reportRow = NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build();
    when(navReportMapper.map(result)).thenReturn(List.of(reportRow));
    when(trackingDifferenceGate.check(TKF100, yesterday))
        .thenReturn(Optional.of("TD breach: fund=TKF100, MODEL_PORTFOLIO TD=0.015"));
    when(navReportEmailSender.sendForReview(any(), eq(result))).thenReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.NOT_SENT);

    verify(navReportEmailSender).sendForReview(any(), eq(result));
    verify(navReportEmailSender, never()).send(any(), any());
    verify(navReportRepository, never()).markAsPublished(any(UUID.class));
    verify(notificationService)
        .sendMessage(
            contains("agent-gateway nav_release (two ✅): fund=TKF100, navDate=2025-01-14\n"),
            eq(SAVINGS));
    verify(notificationService)
        .sendMessage(
            contains("POST navPerUnit, aum and approvedBy to /admin/nav/TKF100/2025-01-14/release"),
            eq(SAVINGS));
    verify(notificationService)
        .sendMessage(contains("recalculated every 5–15 minutes"), eq(SAVINGS));
    verify(navNotifier).notify(result);
  }

  @Test
  void aFirstHoldEmailsTheCsvForReviewAndPostsTheRedMessage() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(unitsRow(yesterday, "TUK75", "9.69941", "969941.07")));
    given(trackingDifferenceGate.check(TUK75, yesterday))
        .willReturn(Optional.of("TD breach: fund=TUK75, MODEL_PORTFOLIO TD=0.015"));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publish(result);

    then(navReportEmailSender).should().sendForReview(any(), eq(result));
    then(notificationService).should().sendMessage(FIRST_HOLD_MESSAGE, SAVINGS);
  }

  @Test
  void aRepeatedHoldWithTheSameValuesPostsOnlyTheRedMessage() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportRepository.findLatestUnsentUnitsRow("TUK75", yesterday))
        .willReturn(Optional.of(unitsRow(yesterday, "TUK75", "9.699410", "969941.0700")));
    given(navReportMapper.map(result))
        .willReturn(List.of(unitsRow(yesterday, "TUK75", "9.69941", "969941.07")));
    given(trackingDifferenceGate.check(TUK75, yesterday))
        .willReturn(Optional.of("TD breach: fund=TUK75, MODEL_PORTFOLIO TD=0.015"));

    navPublisher.publish(result);

    then(navReportEmailSender).shouldHaveNoInteractions();
    then(notificationService).should().sendMessage(REPEATED_HOLD_MESSAGE, SAVINGS);
    var inOrder = inOrder(navReportRepository);
    inOrder.verify(navReportRepository).findLatestUnsentUnitsRow("TUK75", yesterday);
    inOrder
        .verify(navReportRepository)
        .replaceByNavDateAndFundCode(eq(yesterday), eq("TUK75"), any());
  }

  @Test
  void aRepeatedHoldWithAChangedNavEmailsTheCsvAgain() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportRepository.findLatestUnsentUnitsRow("TUK75", yesterday))
        .willReturn(Optional.of(unitsRow(yesterday, "TUK75", "9.70000", "969941.07")));
    given(navReportMapper.map(result))
        .willReturn(List.of(unitsRow(yesterday, "TUK75", "9.69941", "969941.07")));
    given(trackingDifferenceGate.check(TUK75, yesterday))
        .willReturn(Optional.of("TD breach: fund=TUK75, MODEL_PORTFOLIO TD=0.015"));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publish(result);

    then(navReportEmailSender).should().sendForReview(any(), eq(result));
    then(notificationService).should().sendMessage(FIRST_HOLD_MESSAGE, SAVINGS);
  }

  @Test
  void aRepeatedHoldWithAChangedAumEmailsTheCsvAgain() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportRepository.findLatestUnsentUnitsRow("TUK75", yesterday))
        .willReturn(Optional.of(unitsRow(yesterday, "TUK75", "9.69941", "969941.08")));
    given(navReportMapper.map(result))
        .willReturn(List.of(unitsRow(yesterday, "TUK75", "9.69941", "969941.07")));
    given(trackingDifferenceGate.check(TUK75, yesterday))
        .willReturn(Optional.of("TD breach: fund=TUK75, MODEL_PORTFOLIO TD=0.015"));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publish(result);

    then(navReportEmailSender).should().sendForReview(any(), eq(result));
  }

  @Test
  void aRepeatedRevisionWithTheSameValuesPostsOnlyTheRedMessage() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportRepository.findLatestUnsentUnitsRow("TUK75", yesterday))
        .willReturn(Optional.of(unitsRow(yesterday, "TUK75", "9.69941", "969941.07")));
    given(navReportMapper.map(result))
        .willReturn(List.of(unitsRow(yesterday, "TUK75", "9.69941", "969941.07")));

    navPublisher.publishRevision(result, new NavRevision(new BigDecimal("9.75000"), 4));

    then(navReportEmailSender).shouldHaveNoInteractions();
    then(notificationService).should().sendMessage(contains(CSV_EMAILED_EARLIER), eq(SAVINGS));
  }

  @Test
  void aRepeatedRevisionWithChangedValuesEmailsTheCsvAgain() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportRepository.findLatestUnsentUnitsRow("TUK75", yesterday))
        .willReturn(Optional.of(unitsRow(yesterday, "TUK75", "9.70000", "969941.07")));
    given(navReportMapper.map(result))
        .willReturn(List.of(unitsRow(yesterday, "TUK75", "9.69941", "969941.07")));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publishRevision(result, new NavRevision(new BigDecimal("9.75000"), 4));

    then(navReportEmailSender).should().sendForReview(any(), eq(result));
    then(notificationService).should().sendMessage(contains(CSV_EMAILED_NOW), eq(SAVINGS));
  }

  private static final String CSV_EMAILED_NOW = "The CSV report was emailed to funds@tuleva.ee.";
  private static final String CSV_EMAILED_EARLIER =
      "The CSV report was emailed to funds@tuleva.ee earlier, and its NAV and AUM have not changed since.";

  private static final String FIRST_HOLD_MESSAGE =
      """
      🔴 NAV report HELD for review — NOT sent to SEB.
      TD breach: fund=TUK75, MODEL_PORTFOLIO TD=0.015
      The CSV report was emailed to funds@tuleva.ee.
      Until 17:45 today, unless it is released or passes the check first, the NAV is recalculated every 5–15 minutes and this message repeats. After 17:45 nothing repeats it.

      What to do now:
      1. Verify the NAV in the "TUK75 NAV arvutamine ..." email (funds@tuleva.ee) reconciles with the SEB custodian report.
      2. If correct, release it. The release sends the report to SEB; do not forward the email by hand.
         agent-gateway nav_release (two ✅): fund=TUK75, navDate=2025-01-14
         Until agent-gateway has nav_release: GET /admin/nav/TUK75/2025-01-14 shows the values to approve; POST navPerUnit, aum and approvedBy to /admin/nav/TUK75/2025-01-14/release
      3. Optional (needs compliance sign-off) — widen the TD gate going forward:
         INSERT INTO investment_parameter (parameter_name, fund_code, effective_date, numeric_value) VALUES ('TRACKING_BREACH_THRESHOLD', NULL, CURRENT_DATE, 0.005);""";

  private static final String REPEATED_HOLD_MESSAGE =
      FIRST_HOLD_MESSAGE.replace(CSV_EMAILED_NOW, CSV_EMAILED_EARLIER);

  private static NavReportRow unitsRow(
      LocalDate navDate, String fundCode, String navPerUnit, String aum) {
    return NavReportRow.builder()
        .navDate(navDate)
        .fundCode(fundCode)
        .accountType("UNITS")
        .accountName("Total outstanding units:")
        .marketPrice(new BigDecimal(navPerUnit))
        .marketValue(new BigDecimal(aum))
        .build();
  }

  @Test
  void aHeldTkf100NavLeavesItsDealingDayWithoutAPublicNav() {
    LocalDate calculationDay = LocalDate.of(2025, 1, 15);
    LocalDate dealingDay = LocalDate.of(2025, 1, 14);
    var fundValues = new InMemoryFundValues();
    var publisher =
        new NavPublisher(
            new SavingsFundPublicNav(fundValues, fundValues),
            navReportMapper,
            navReportRepository,
            navReportEmailSender,
            navNotifier,
            notificationService,
            trackingDifferenceGate,
            pipelineTracker,
            transactionOperations);
    var result =
        NavCalculationResult.builder()
            .fund(TKF100)
            .calculationDate(calculationDay)
            .positionReportDate(dealingDay)
            .priceDate(dealingDay)
            .navPerUnit(new BigDecimal("9.6994"))
            .aum(new BigDecimal("969940.00"))
            .calculatedAt(Instant.parse("2025-01-15T13:20:00Z"))
            .securitiesDetail(List.of())
            .build();
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(dealingDay).fundCode("TKF100").build()));
    given(trackingDifferenceGate.check(TKF100, dealingDay))
        .willReturn(Optional.of("TD breach: fund=TKF100, MODEL_PORTFOLIO TD=0.015"));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    publisher.publish(result);

    then(navReportEmailSender).should(never()).send(any(), any());
    assertThat(fundValues.getValueForDate(TKF100.getIsin(), dealingDay)).isEmpty();
    assertThat(fundValues.getValueForDate(TKF100.getAumKey(), dealingDay)).isEmpty();
  }

  @Test
  void publish_writesNoPublicNav_whenTheTdGateHoldsATkf100Nav() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(trackingDifferenceGate.check(TKF100, yesterday))
        .willReturn(Optional.of("TD breach: fund=TKF100, MODEL_PORTFOLIO TD=0.015"));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publish(result);

    then(fundValueWriter).should(never()).save(any());
  }

  @Test
  void publish_writesNoPublicNav_whenSebAlreadyHasATkf100NavForTheDate() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(navReportRepository.findPublishedNavPerUnit(yesterday, "TKF100", "NAV"))
        .willReturn(Optional.of(new BigDecimal("9.75000")));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publish(result);

    then(fundValueWriter).should(never()).save(any());
  }

  @Test
  void publish_writesThePublicNavBeforeTheSebEmail_soIssuingDoesNotWaitForTheEmail() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(navReportEmailSender.send(any(), eq(result))).willReturn(false);

    navPublisher.publish(result);

    var inOrder = inOrder(fundValueWriter, navReportEmailSender);
    inOrder.verify(fundValueWriter, times(2)).save(any());
    inOrder.verify(navReportEmailSender).send(any(), eq(result));
  }

  @Test
  void aHeldTkf100NavNotYetPublicSaysTheWebsiteStillShowsThePreviousNav() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(trackingDifferenceGate.check(TKF100, yesterday))
        .willReturn(Optional.of("TD breach: fund=TKF100, MODEL_PORTFOLIO TD=0.015"));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publish(result);

    then(notificationService).should().sendMessage(HELD_TKF100_NAV_NOT_YET_PUBLIC, SAVINGS);
  }

  @Test
  void aHeldTkf100NavAlreadyPublicSaysToReleaseItAgainForSeb() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(fundValueQueries.getValueForDate(TKF100.getIsin(), yesterday))
        .willReturn(Optional.of(publicValue(TKF100.getIsin(), yesterday, "9.69941")));
    given(fundValueQueries.getValueForDate(TKF100.getAumKey(), yesterday))
        .willReturn(Optional.of(publicValue(TKF100.getAumKey(), yesterday, "969941.07")));
    given(trackingDifferenceGate.check(TKF100, yesterday))
        .willReturn(Optional.of("TD breach: fund=TKF100, MODEL_PORTFOLIO TD=0.015"));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publish(result);

    then(notificationService)
        .should()
        .sendMessage(
            HELD_TKF100_NAV_NOT_YET_PUBLIC.replace(NOT_YET_PUBLIC_LINE, ALREADY_PUBLIC_LINE),
            SAVINGS);
  }

  @Test
  void aHeldTkf100NavWithAnotherPublicNavSaysToCorrectIndexValuesBeforeTheRelease() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(fundValueQueries.getValueForDate(TKF100.getIsin(), yesterday))
        .willReturn(Optional.of(publicValue(TKF100.getIsin(), yesterday, "9.70000")));
    given(fundValueQueries.getValueForDate(TKF100.getAumKey(), yesterday))
        .willReturn(Optional.of(publicValue(TKF100.getAumKey(), yesterday, "969941.07")));
    given(trackingDifferenceGate.check(TKF100, yesterday))
        .willReturn(Optional.of("TD breach: fund=TKF100, MODEL_PORTFOLIO TD=0.015"));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publish(result);

    then(notificationService)
        .should()
        .sendMessage(
            HELD_TKF100_NAV_NOT_YET_PUBLIC.replace(NOT_YET_PUBLIC_LINE, ANOTHER_PUBLIC_NAV_LINE),
            SAVINGS);
  }

  private static final String NOT_YET_PUBLIC_LINE =
      "The website still shows the previous NAV, and issuing and redemptions wait until this one is released.";
  private static final String ALREADY_PUBLIC_LINE =
      "The website, issuing and redemptions already use this NAV (it is in index_values), but SEB does not have it yet: release it again to send it to SEB.";
  private static final String ANOTHER_PUBLIC_NAV_LINE =
      "index_values holds another NAV for this date (publicNav=9.70000, publicAum=969941.07): correct it by hand first, the release refuses while it differs.";

  private static final String HELD_TKF100_NAV_NOT_YET_PUBLIC =
      """
      🔴 NAV report HELD for review — NOT sent to SEB.
      TD breach: fund=TKF100, MODEL_PORTFOLIO TD=0.015
      The CSV report was emailed to funds@tuleva.ee.
      %s
      Until 17:45 today, unless it is released or passes the check first, the NAV is recalculated every 5–15 minutes and this message repeats. After 17:45 nothing repeats it.

      What to do now:
      1. Verify the NAV in the "TKF100 NAV arvutamine ..." email (funds@tuleva.ee) reconciles with the SEB custodian report.
      2. If correct, release it. The release sends the report to SEB; do not forward the email by hand.
         agent-gateway nav_release (two ✅): fund=TKF100, navDate=2025-01-14
         Until agent-gateway has nav_release: GET /admin/nav/TKF100/2025-01-14 shows the values to approve; POST navPerUnit, aum and approvedBy to /admin/nav/TKF100/2025-01-14/release
      3. Optional (needs compliance sign-off) — widen the TD gate going forward:
         INSERT INTO investment_parameter (parameter_name, fund_code, effective_date, numeric_value) VALUES ('TRACKING_BREACH_THRESHOLD', NULL, CURRENT_DATE, 0.005);"""
          .formatted(NOT_YET_PUBLIC_LINE);

  @Test
  void publish_holdsARecalculationOfADateSebAlreadyHasForReview_insteadOfSendingIt() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    var reportRow = NavReportRow.builder().navDate(yesterday).fundCode("TUK75").build();
    given(navReportMapper.map(result)).willReturn(List.of(reportRow));
    given(navReportRepository.findPublishedNavPerUnit(yesterday, "TUK75", "NAV"))
        .willReturn(Optional.of(new BigDecimal("9.75000")));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.NOT_SENT);

    verify(navReportEmailSender, never()).send(any(), any());
    verify(navReportRepository, never()).markAsPublished(any(UUID.class));
    verify(trackingDifferenceGate, never()).check(any(), any());
    verify(notificationService)
        .sendMessage(
            contains(
                "SEB already has a NAV for this date: sentNav=9.75000, recalculatedNav=9.69941"),
            eq(SAVINGS));
  }

  @Test
  void publish_sendsNothing_whenAReleaseReachedSebWhileTheGateRan() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    var reportRow = NavReportRow.builder().navDate(yesterday).fundCode("TUK75").build();
    given(navReportMapper.map(result)).willReturn(List.of(reportRow));
    given(navReportRepository.isOvertakenOnceTheDateIsLocked(eq("TUK75"), eq(yesterday), any()))
        .willReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.NOT_SENT);

    then(navReportEmailSender).should(never()).send(any(), any());
    then(navReportEmailSender).should(never()).sendForReview(any(), any());
    then(navReportRepository).should(never()).markAsPublished(any(UUID.class));
  }

  @Test
  void publish_postsNoRevisionAlarm_whenThisCalculationWasReleasedBeforeTheCheckSawIt() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TUK75").build()));
    given(navReportRepository.findPublishedNavPerUnit(yesterday, "TUK75", "NAV"))
        .willReturn(Optional.of(new BigDecimal("9.69941")));
    given(
            navReportRepository.isReleasedOrReplacedOnceTheDateIsLocked(
                eq("TUK75"), eq(yesterday), any()))
        .willReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.NOT_SENT);

    then(navReportEmailSender).shouldHaveNoInteractions();
    then(notificationService).should(never()).sendMessage(any(), eq(SAVINGS));
  }

  @Test
  void publish_holdsNothingForReview_whenAReleaseReachedSebWhileTheGateRan() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TUK75").build()));
    given(trackingDifferenceGate.check(TUK75, yesterday))
        .willReturn(Optional.of("TD breach: fund=TUK75, MODEL_PORTFOLIO TD=0.015"));
    given(navReportRepository.isOvertakenOnceTheDateIsLocked(eq("TUK75"), eq(yesterday), any()))
        .willReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.NOT_SENT);

    then(navReportEmailSender).shouldHaveNoInteractions();
    then(notificationService).should(never()).sendMessage(any(), eq(SAVINGS));
  }

  @Test
  void publish_holdsATkf100RecalculationWhoseNavDiffersFromThePublicNav_insteadOfSendingIt() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(fundValueQueries.getValueForDate(TKF100.getIsin(), yesterday))
        .willReturn(Optional.of(publicValue(TKF100.getIsin(), yesterday, "9.70000")));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.NOT_SENT);

    then(navReportEmailSender).should(never()).send(any(), any());
    then(navReportRepository).should(never()).markAsPublished(any(UUID.class));
    then(notificationService)
        .should()
        .sendMessage(
            contains(
                "The public NAV in index_values differs from the recalculation: publicNav=9.70000, recalculatedNav=9.69941"),
            eq(SAVINGS));
    then(notificationService)
        .should()
        .sendMessage(
            contains(
                "Or release it once index_values holds its values; the release refuses while they differ."),
            eq(SAVINGS));
  }

  @Test
  void publish_holdsATkf100RecalculationWhoseAumDiffersFromThePublicAum_insteadOfSendingIt() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(fundValueQueries.getValueForDate(TKF100.getIsin(), yesterday))
        .willReturn(Optional.of(publicValue(TKF100.getIsin(), yesterday, "9.69941")));
    given(fundValueQueries.getValueForDate(TKF100.getAumKey(), yesterday))
        .willReturn(Optional.of(publicValue(TKF100.getAumKey(), yesterday, "1.00")));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.NOT_SENT);

    then(navReportEmailSender).should(never()).send(any(), any());
  }

  @Test
  void publish_sendsATkf100RecalculationThatMatchesThePublicNavAndAum() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(fundValueQueries.getValueForDate(TKF100.getIsin(), yesterday))
        .willReturn(Optional.of(publicValue(TKF100.getIsin(), yesterday, "9.699410")));
    given(fundValueQueries.getValueForDate(TKF100.getAumKey(), yesterday))
        .willReturn(
            Optional.of(publicValue(TKF100.getAumKey(), yesterday, result.aum().toPlainString())));
    given(navReportEmailSender.send(any(), eq(result))).willReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.SENT);
  }

  @Test
  void publish_comparesTheRecalculationWithThePublicNavAtThePrecisionIndexValuesStores() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result =
        buildResult(
            TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"), "969941.0712345");
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(fundValueQueries.getValueForDate(TKF100.getIsin(), yesterday))
        .willReturn(Optional.of(publicValue(TKF100.getIsin(), yesterday, "9.69941")));
    given(fundValueQueries.getValueForDate(TKF100.getAumKey(), yesterday))
        .willReturn(Optional.of(publicValue(TKF100.getAumKey(), yesterday, "969941.07123")));
    given(navReportEmailSender.send(any(), eq(result))).willReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.SENT);
  }

  @Test
  void publish_doesNotLookUpAPublicNavForAPensionFund() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TUK75").build()));
    given(navReportEmailSender.send(any(), eq(result))).willReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.SENT);

    then(fundValueQueries).shouldHaveNoInteractions();
  }

  private static FundValue publicValue(String key, LocalDate date, String value) {
    return new FundValue(
        key, date, new BigDecimal(value), "TULEVA", Instant.parse("2025-01-15T13:20:00Z"));
  }

  @Test
  void publish_sendsEmail_whenTdGatePasses() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    Instant calcTime = Instant.parse("2025-01-15T14:00:00Z");

    var result = buildResult(TKF100, today, yesterday, calcTime);

    var reportRow = NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build();
    when(navReportMapper.map(result)).thenReturn(List.of(reportRow));
    when(trackingDifferenceGate.check(TKF100, yesterday)).thenReturn(Optional.empty());
    when(navReportEmailSender.send(any(), eq(result))).thenReturn(true);

    assertThat(navPublisher.publish(result)).isEqualTo(NavPublication.SENT);

    verify(navReportEmailSender).send(any(), eq(result));
    verify(navReportRepository).markAsPublished(reportRow.getCalculationId());
  }

  @Test
  void publish_sendsEmail_whenTdGateThrowsException() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    Instant calcTime = Instant.parse("2025-01-15T14:00:00Z");

    var result = buildResult(TKF100, today, yesterday, calcTime);

    var reportRow = NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build();
    when(navReportMapper.map(result)).thenReturn(List.of(reportRow));
    when(trackingDifferenceGate.check(TKF100, yesterday))
        .thenThrow(new RuntimeException("gate error"));
    when(navReportEmailSender.send(any(), eq(result))).thenReturn(true);

    navPublisher.publish(result);

    verify(fundValueWriter, times(2)).save(any());
    verify(navReportEmailSender).send(any(), eq(result));
    verify(navReportRepository).markAsPublished(reportRow.getCalculationId());
  }

  @Test
  void
      publishRevision_persistsRowsAndRoutesToInternalReviewUnpublished_withoutTrusteeEmailOrFundValues() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    var reportRow = NavReportRow.builder().navDate(yesterday).fundCode("TUK75").build();
    given(navReportMapper.map(result)).willReturn(List.of(reportRow));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publishRevision(result, new NavRevision(new BigDecimal("9.75000"), 4));

    verify(navReportRepository).replaceByNavDateAndFundCode(eq(yesterday), eq("TUK75"), any());
    assertThat(reportRow.getCalculationId()).isNotNull();
    verify(navReportEmailSender).sendForReview(any(), eq(result));
    verify(navReportRepository, never()).markAsPublished(any(UUID.class));
    verify(notificationService)
        .sendMessage(
            contains("agent-gateway nav_release (two ✅): fund=TUK75, navDate=2025-01-14\n"),
            eq(SAVINGS));
    verify(notificationService)
        .sendMessage(
            contains(
                "Position report re-imported with 4 changed rows: publishedNav=9.75000, revisedNav=9.69941 (-0.52%)"),
            eq(SAVINGS));
    verify(navReportEmailSender, never()).send(any(), any());
    verify(fundValueWriter, never()).save(any());
    verify(trackingDifferenceGate, never()).check(any(), any());
    verify(navNotifier, never()).notify(any());
  }

  @Test
  void publishRevision_throws_whenNoReportRowsPersisted() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TUK75, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result)).willReturn(List.of());

    assertThatThrownBy(
            () -> navPublisher.publishRevision(result, new NavRevision(new BigDecimal("9.75"), 1)))
        .isInstanceOf(IllegalStateException.class);

    verify(navReportEmailSender, never()).sendForReview(any(), any());
    verify(navReportRepository, never()).markAsPublished(any(UUID.class));
  }

  @Test
  void publishRevision_pointsAtFundValueApiCorrection_forSavingsFund() {
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var result = buildResult(TKF100, today, yesterday, Instant.parse("2025-01-15T14:00:00Z"));
    given(navReportMapper.map(result))
        .willReturn(List.of(NavReportRow.builder().navDate(yesterday).fundCode("TKF100").build()));
    given(navReportEmailSender.sendForReview(any(), eq(result))).willReturn(true);

    navPublisher.publishRevision(result, new NavRevision(new BigDecimal("9.75000"), 1));

    verify(notificationService).sendMessage(contains("index_values"), eq(SAVINGS));
    verify(fundValueWriter, never()).save(any());
  }

  private NavCalculationResult buildResult(
      ee.tuleva.onboarding.tulevafund.TulevaFund fund,
      LocalDate calculationDate,
      LocalDate positionReportDate,
      Instant calculatedAt) {
    return buildResult(fund, calculationDate, positionReportDate, calculatedAt, "969941.07");
  }

  private NavCalculationResult buildResult(
      ee.tuleva.onboarding.tulevafund.TulevaFund fund,
      LocalDate calculationDate,
      LocalDate positionReportDate,
      Instant calculatedAt,
      String aum) {
    return NavCalculationResult.builder()
        .fund(fund)
        .calculationDate(calculationDate)
        .securitiesValue(new BigDecimal("900000.00"))
        .cashPosition(new BigDecimal("50000.00"))
        .receivables(new BigDecimal("10000.00"))
        .pendingSubscriptions(new BigDecimal("25000.00"))
        .pendingRedemptions(new BigDecimal("10000.00"))
        .managementFeeAccrual(new BigDecimal("52.08"))
        .depotFeeAccrual(new BigDecimal("6.85"))
        .payables(new BigDecimal("5000.00"))
        .blackrockAdjustment(BigDecimal.ZERO)
        .aum(new BigDecimal(aum))
        .unitsOutstanding(new BigDecimal("100000.00000"))
        .navPerUnit(new BigDecimal("9.69941"))
        .positionReportDate(positionReportDate)
        .priceDate(positionReportDate)
        .calculatedAt(calculatedAt)
        .securitiesDetail(List.of())
        .build();
  }

  private static final class InMemoryFundValues implements FundValueWriter, FundValueQueries {

    private final List<FundValue> values = new ArrayList<>();

    @Override
    public Optional<FundValue> save(FundValue fundValue) {
      values.add(fundValue);
      return Optional.of(fundValue);
    }

    @Override
    public Optional<FundValue> getLatestValue(String key, LocalDate date) {
      return values.stream()
          .filter(value -> value.key().equals(key))
          .filter(value -> !value.date().isAfter(date))
          .max(comparing(FundValue::date));
    }

    @Override
    public Optional<FundValue> getValueForDate(String key, LocalDate date) {
      return values.stream()
          .filter(value -> value.key().equals(key))
          .filter(value -> value.date().equals(date))
          .findFirst();
    }

    @Override
    public Optional<FundValue> findLastValueForFund(String fund) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Optional<LocalDate> findEarliestDateForKey(String key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public List<FundValue> findValuesBetweenDates(
        String fundKey, LocalDate startDate, LocalDate endDate) {
      throw new UnsupportedOperationException();
    }
  }
}
