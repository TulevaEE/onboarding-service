package ee.tuleva.onboarding.party;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;

import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(BAD_GATEWAY)
public class RegisterPersonLookupFailed extends RuntimeException {

  public RegisterPersonLookupFailed() {
    super("Population register gave no usable answer");
  }
}
