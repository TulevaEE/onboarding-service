package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.DeskConfirmation.DESK_AGREES_TO_LEAVE_THE_LATE_ORIGINAL_UNEXECUTED;
import static ee.tuleva.onboarding.investment.transaction.DeskConfirmation.DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.FAILED;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.MANUAL;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.SENDING;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.UNKNOWN;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;

import ee.tuleva.onboarding.investment.transaction.export.OrderEmail;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailState;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus;
import ee.tuleva.onboarding.investment.transaction.export.RecipientState;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class AfterSendChecksTest {

  private static final Instant NOW = Instant.parse("2026-11-02T10:00:00Z");
  private static final Instant A_MINUTE_AGO = NOW.minusSeconds(60);
  private static final Instant AN_HOUR_AGO = NOW.minusSeconds(3600);

  @Test
  void aFailedEmailIsSentAgainWithoutTheDesksWord() {
    assertThatCode(
            () -> AfterSendChecks.requireOpenToSendAgain(email(FAILED, AN_HOUR_AGO), null, NOW))
        .doesNotThrowAnyException();
  }

  @Test
  void anEmailWhoseResultIsUnknown_isSentAgainOnlyOnTheDesksWordThatTheOrdersDidNotArrive() {
    var unknown = email(UNKNOWN, AN_HOUR_AGO);

    assertRefused(() -> AfterSendChecks.requireOpenToSendAgain(unknown, null, NOW), BAD_REQUEST);
    assertRefused(
        () ->
            AfterSendChecks.requireOpenToSendAgain(
                unknown, DESK_AGREES_TO_LEAVE_THE_LATE_ORIGINAL_UNEXECUTED, NOW),
        BAD_REQUEST);
    assertThatCode(
            () ->
                AfterSendChecks.requireOpenToSendAgain(
                    unknown, DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE, NOW))
        .doesNotThrowAnyException();
  }

  @Test
  void anEmailStillBeingSent_isNotSentAgain_untilItsSendIsAbandoned() {
    assertRefused(
        () ->
            AfterSendChecks.requireOpenToSendAgain(
                email(SENDING, A_MINUTE_AGO), DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE, NOW),
        CONFLICT);
    assertRefused(
        () -> AfterSendChecks.requireOpenToSendAgain(email(SENDING, AN_HOUR_AGO), null, NOW),
        BAD_REQUEST);
    assertThatCode(
            () ->
                AfterSendChecks.requireOpenToSendAgain(
                    email(SENDING, AN_HOUR_AGO), DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE, NOW))
        .doesNotThrowAnyException();
  }

  @Test
  void aSentEmail_isSentAgainOnlyAfterABounceOrADelay_onTheDesksMatchingWord() {
    assertRefused(
        () ->
            AfterSendChecks.requireOpenToSendAgain(
                email(SENT, AN_HOUR_AGO), DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE, NOW),
        CONFLICT);
    var bounced = email(SENT, AN_HOUR_AGO, recipient(AN_HOUR_AGO, null));
    assertRefused(() -> AfterSendChecks.requireOpenToSendAgain(bounced, null, NOW), BAD_REQUEST);
    assertThatCode(
            () ->
                AfterSendChecks.requireOpenToSendAgain(
                    bounced, DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE, NOW))
        .doesNotThrowAnyException();
    var delayed = email(SENT, AN_HOUR_AGO, recipient(null, AN_HOUR_AGO));
    assertRefused(
        () ->
            AfterSendChecks.requireOpenToSendAgain(
                delayed, DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE, NOW),
        BAD_REQUEST);
    assertThatCode(
            () ->
                AfterSendChecks.requireOpenToSendAgain(
                    delayed, DESK_AGREES_TO_LEAVE_THE_LATE_ORIGINAL_UNEXECUTED, NOW))
        .doesNotThrowAnyException();
  }

  @Test
  void anEmailMarkedSentByHand_isNotSentAgain() {
    assertRefused(
        () ->
            AfterSendChecks.requireOpenToSendAgain(
                email(MANUAL, AN_HOUR_AGO), DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE, NOW),
        CONFLICT);
  }

  @ParameterizedTest
  @EnumSource(
      value = OrderEmailStatus.class,
      names = {"FAILED", "UNKNOWN"})
  void aFailedOrUnknownEmailIsMarkedSentByHand(OrderEmailStatus status) {
    assertThatCode(() -> AfterSendChecks.requireOpenToMarkSent(email(status, AN_HOUR_AGO), NOW))
        .doesNotThrowAnyException();
  }

  @Test
  void anEmailIsMarkedSentByHand_onlyWhileItsOutcomeIsInDoubt() {
    assertRefused(
        () -> AfterSendChecks.requireOpenToMarkSent(email(SENDING, A_MINUTE_AGO), NOW), CONFLICT);
    assertRefused(
        () -> AfterSendChecks.requireOpenToMarkSent(email(SENT, AN_HOUR_AGO), NOW), CONFLICT);
    assertRefused(
        () -> AfterSendChecks.requireOpenToMarkSent(email(MANUAL, AN_HOUR_AGO), NOW), CONFLICT);
    assertThatCode(
            () ->
                AfterSendChecks.requireOpenToMarkSent(
                    email(SENT, AN_HOUR_AGO, recipient(AN_HOUR_AGO, null)), NOW))
        .doesNotThrowAnyException();
    assertThatCode(() -> AfterSendChecks.requireOpenToMarkSent(email(SENDING, AN_HOUR_AGO), NOW))
        .doesNotThrowAnyException();
  }

  private static void assertRefused(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable check, HttpStatus status) {
    assertThatThrownBy(check)
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            exception ->
                org.assertj.core.api.Assertions.assertThat(exception.getStatusCode())
                    .isEqualTo(status));
  }

  private static RecipientState recipient(
      @Nullable Instant bouncedAt, @Nullable Instant deferredAt) {
    return new RecipientState(
        "desk@ft.example",
        "TO",
        "m-1",
        "sent",
        null,
        bouncedAt,
        bouncedAt == null ? null : "hard_bounce",
        deferredAt);
  }

  private static OrderEmailState email(
      OrderEmailStatus status, Instant statusAt, RecipientState... recipients) {
    return new OrderEmailState(
        7L,
        41L,
        OrderEmail.FT,
        null,
        status,
        statusAt,
        "staff1@tuleva.ee",
        1,
        status == MANUAL ? "desk confirmed" : null,
        null,
        3L,
        List.of(recipients));
  }
}
