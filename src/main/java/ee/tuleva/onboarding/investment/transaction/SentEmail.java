package ee.tuleva.onboarding.investment.transaction;

import static org.springframework.http.HttpStatus.CONFLICT;

import ee.tuleva.onboarding.investment.transaction.export.DayPackage;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmail;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailState;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.springframework.web.server.ResponseStatusException;

@NullMarked
final class SentEmail {

  private final OrderEmailState state;
  private final RecordedSend recorded;

  SentEmail(OrderEmailState state, RecordedSend recorded) {
    this.state = state;
    this.recorded = recorded;
  }

  OrderEmailState state() {
    return state;
  }

  long id() {
    return state.id();
  }

  OrderEmail email() {
    return state.email();
  }

  OrderSend send() {
    return recorded.send();
  }

  long orderSendId() {
    return recorded.id();
  }

  DayPackage dayPackage() {
    DashboardPackage dashboard = recorded.send().dashboard();
    String textOverride = state.textOverride();
    return new DayPackage(
        recorded.send().stamp(),
        dashboard == null ? null : dashboard.packageVersion(),
        textOverride == null ? Map.of() : Map.of(state.email(), textOverride));
  }

  boolean wasFirstConfirmedOnTheDashboardBy(String email) {
    DashboardPackage dashboard = recorded.send().dashboard();
    return dashboard != null && dashboard.wasFirstConfirmedBy(email);
  }

  ResponseStatusException changedMeanwhile() {
    return new ResponseStatusException(
        CONFLICT,
        "The email changed since it was read, reload it: orderEmailId="
            + state.id()
            + ", version="
            + state.version());
  }
}
