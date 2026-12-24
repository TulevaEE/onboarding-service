package ee.tuleva.onboarding.investment.transaction;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import org.springframework.http.HttpStatus;

public enum RegisterCorrectionRefusal {
  ORDER_NOT_FOUND(NOT_FOUND),
  EXECUTION_NOT_FOUND(NOT_FOUND),
  NOT_APPROVED_BY_THE_STATED_OPERATOR(FORBIDDEN),
  PROPOSED_AND_APPROVED_BY_ONE_PERSON(FORBIDDEN),
  PROPOSAL_ALREADY_APPLIED(CONFLICT),
  ORDER_NOT_SENT(CONFLICT),
  ORDER_ALREADY_HAS_AN_EXECUTION(CONFLICT),
  BROKER_REFERENCE_IN_USE(CONFLICT),
  ORDER_NOT_SETTLED(CONFLICT),
  DATE_CHANGED_SINCE_PROPOSED(CONFLICT),
  SETTLEMENT_BEFORE_TRADE(BAD_REQUEST),
  DATE_UNCHANGED(BAD_REQUEST);

  private final HttpStatus status;

  RegisterCorrectionRefusal(HttpStatus status) {
    this.status = status;
  }

  HttpStatus status() {
    return status;
  }
}
