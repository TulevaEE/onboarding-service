package ee.tuleva.onboarding.event.broadcasting;

import ee.tuleva.onboarding.auth.ClientConnection;
import ee.tuleva.onboarding.auth.event.AfterTokenGrantedEvent;
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class LoginEventBroadcaster {

  private final LoginRecorder loginRecorder;
  private final ClientConnection clientConnection;

  @EventListener
  public void onAfterTokenGrantedEvent(AfterTokenGrantedEvent event) {
    AuthenticatedPerson person = event.getPerson();
    Map<String, @Nullable Object> login = new HashMap<>(person.getAttributesToRecord());

    login.put("method", event.getGrantType());
    if (event.isIdCard()) {
      login.put("document", event.getIdDocumentType());
    }

    loginRecorder.record(person, event.getAccessToken(), login, clientConnection.origin());
  }
}
