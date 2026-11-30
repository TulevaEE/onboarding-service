package ee.tuleva.onboarding.event.broadcasting;

import static ee.tuleva.onboarding.event.TrackableEvent.COUNTRY;
import static ee.tuleva.onboarding.event.TrackableEvent.IP_ADDRESS;
import static ee.tuleva.onboarding.event.TrackableEvent.USER_AGENT;

import ee.tuleva.onboarding.auth.ClientConnection;
import ee.tuleva.onboarding.auth.ClientOrigin;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

final class RequestOrigin {

  private RequestOrigin() {}

  static Map<String, Object> readOnTheRequestThread(ClientConnection clientConnection) {
    ClientOrigin origin = clientConnection.origin();
    Map<String, Object> entries = new HashMap<>();
    putIfKnown(entries, IP_ADDRESS, origin.ipAddress());
    putIfKnown(entries, COUNTRY, origin.country());
    putIfKnown(entries, USER_AGENT, origin.userAgent());
    return entries;
  }

  private static void putIfKnown(Map<String, Object> entries, String key, @Nullable String value) {
    if (value != null) {
      entries.put(key, value);
    }
  }
}
