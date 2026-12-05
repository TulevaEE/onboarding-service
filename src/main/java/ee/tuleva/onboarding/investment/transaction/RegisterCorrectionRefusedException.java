package ee.tuleva.onboarding.investment.transaction;

import lombok.Getter;

@Getter
public class RegisterCorrectionRefusedException extends RuntimeException {

  private final RegisterCorrectionRefusal refusal;

  RegisterCorrectionRefusedException(RegisterCorrectionRefusal refusal, String message) {
    super(message);
    this.refusal = refusal;
  }
}
