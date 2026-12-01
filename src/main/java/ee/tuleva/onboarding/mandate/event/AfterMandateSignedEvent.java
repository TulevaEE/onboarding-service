package ee.tuleva.onboarding.mandate.event;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.country.Country;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.user.User;
import java.util.Locale;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEvent;

@Getter
public class AfterMandateSignedEvent extends ApplicationEvent {

  private final User user;
  private final Mandate mandate;
  private final Locale locale;
  private final ClientOrigin origin;

  public AfterMandateSignedEvent(
      Object source, User user, Mandate mandate, Locale locale, ClientOrigin origin) {
    super(source);
    this.user = user;
    this.mandate = mandate;
    this.locale = locale;
    this.origin = origin;
  }

  public Integer getPillar() {
    return mandate.getPillar();
  }

  public @Nullable Country getAddress() {
    return mandate.getAddress();
  }
}
