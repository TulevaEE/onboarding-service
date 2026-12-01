package ee.tuleva.onboarding.event;

import static ee.tuleva.onboarding.auth.ClientOrigin.UNKNOWN;
import static ee.tuleva.onboarding.event.TrackableEventType.MANDATE_SUCCESSFUL;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.auth.principal.PersonImpl;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TrackableEventTest {

  private static final PersonImpl PERSON =
      PersonImpl.builder().personalCode("38888888888").firstName("First").lastName("Last").build();

  @Test
  void recordsTheAddressCountryAndBrowserOfTheOriginBesideTheEventData() {
    var event =
        new TrackableEvent(
            PERSON,
            MANDATE_SUCCESSFUL,
            Map.of("pillar", 2),
            new ClientOrigin("203.0.113.7", "EE", "Mozilla/5.0"));

    assertThat(event)
        .isEqualTo(
            new TrackableEvent(
                PERSON,
                MANDATE_SUCCESSFUL,
                Map.of(
                    "pillar", 2,
                    "ipAddress", "203.0.113.7",
                    "country", "EE",
                    "userAgent", "Mozilla/5.0")));
  }

  @Test
  void auditsTheOriginItRecords() {
    var event =
        new TrackableEvent(
            PERSON,
            MANDATE_SUCCESSFUL,
            Map.of("pillar", 2),
            new ClientOrigin("203.0.113.7", "EE", "Mozilla/5.0"));

    assertThat(event.getAuditEvent().getData())
        .isEqualTo(
            Map.of(
                "pillar", 2,
                "ipAddress", "203.0.113.7",
                "country", "EE",
                "userAgent", "Mozilla/5.0"));
  }

  @Test
  void leavesOutWhatIsNotKnownAboutTheOrigin() {
    var event =
        new TrackableEvent(
            PERSON,
            MANDATE_SUCCESSFUL,
            Map.of("pillar", 2),
            new ClientOrigin("203.0.113.7", null, null));

    assertThat(event)
        .isEqualTo(
            new TrackableEvent(
                PERSON, MANDATE_SUCCESSFUL, Map.of("pillar", 2, "ipAddress", "203.0.113.7")));
  }

  @Test
  void recordsNoOriginOutsideOfARequest() {
    var event = new TrackableEvent(PERSON, MANDATE_SUCCESSFUL, Map.of("pillar", 2), UNKNOWN);

    assertThat(event)
        .isEqualTo(new TrackableEvent(PERSON, MANDATE_SUCCESSFUL, Map.of("pillar", 2)));
  }
}
