package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.DeskConfirmation.DESK_AGREES_TO_LEAVE_THE_LATE_ORIGINAL_UNEXECUTED;
import static ee.tuleva.onboarding.investment.transaction.DeskConfirmation.DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.SENDING;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;

import ee.tuleva.onboarding.investment.transaction.export.OrderEmailState;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.web.server.ResponseStatusException;

@NullMarked
final class AfterSendChecks {

  private static final Duration SEND_ABANDONED_AFTER_MORE_THAN_3_MANDRILL_TRIES_OF_10S_PLUS_30S =
      Duration.ofMinutes(5);

  private AfterSendChecks() {}

  static void requireOpenToSendAgain(
      OrderEmailState email, @Nullable DeskConfirmation desk, Instant now) {
    requireNotBeingSent(email, now);
    switch (email.status()) {
      case FAILED -> {}
      case UNKNOWN, SENDING -> requireDesksWord(email, DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE, desk);
      case SENT -> requireDesksWordOnTheSentEmail(email, desk);
      case MANUAL -> throw conflict("The email was marked sent by hand", email);
    }
  }

  static void requireOpenToMarkSent(OrderEmailState email, Instant now) {
    requireNotBeingSent(email, now);
    switch (email.status()) {
      case FAILED, UNKNOWN, SENDING -> {}
      case SENT -> requireSomethingSaysItDidNotArrive(email);
      case MANUAL -> throw conflict("The email was marked sent by hand", email);
    }
  }

  private static void requireDesksWordOnTheSentEmail(
      OrderEmailState email, @Nullable DeskConfirmation desk) {
    requireSomethingSaysItDidNotArrive(email);
    requireDesksWord(
        email,
        email.bounced()
            ? DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE
            : DESK_AGREES_TO_LEAVE_THE_LATE_ORIGINAL_UNEXECUTED,
        desk);
  }

  private static void requireSomethingSaysItDidNotArrive(OrderEmailState email) {
    if (!email.bounced() && !email.delayed()) {
      throw conflict("The email went out and nothing says it did not arrive", email);
    }
  }

  private static void requireNotBeingSent(OrderEmailState email, Instant now) {
    if (email.status() == SENDING
        && email
            .statusAt()
            .isAfter(now.minus(SEND_ABANDONED_AFTER_MORE_THAN_3_MANDRILL_TRIES_OF_10S_PLUS_30S))) {
      throw conflict("The email is being sent right now", email);
    }
  }

  private static void requireDesksWord(
      OrderEmailState email, DeskConfirmation needed, @Nullable DeskConfirmation given) {
    if (needed != given) {
      throw new ResponseStatusException(
          BAD_REQUEST,
          "The email may have reached the desk, send it again only on the desk's word:"
              + " orderEmailId="
              + email.id()
              + ", status="
              + email.status()
              + ", deskConfirmationNeeded="
              + needed
              + ", deskConfirmationGiven="
              + given);
    }
  }

  private static ResponseStatusException conflict(String reason, OrderEmailState email) {
    return new ResponseStatusException(
        CONFLICT, reason + ": orderEmailId=" + email.id() + ", status=" + email.status());
  }
}
