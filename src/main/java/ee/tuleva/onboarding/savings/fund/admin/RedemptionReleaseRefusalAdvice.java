package ee.tuleva.onboarding.savings.fund.admin;

import static java.util.Objects.requireNonNullElse;
import static org.springframework.http.HttpStatus.CONFLICT;

import ee.tuleva.onboarding.savings.fund.redemption.RedemptionReleaseRefusedException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice(assignableTypes = SavingsFundAdminController.class)
class RedemptionReleaseRefusalAdvice {

  @ExceptionHandler(RedemptionReleaseRefusedException.class)
  ResponseEntity<String> refuse(RedemptionReleaseRefusedException refusal) {
    var reason = requireNonNullElse(refusal.getMessage(), refusal.toString());
    log.info("Admin redemption release refused: reason={}", reason);
    return ResponseEntity.status(CONFLICT).body(reason);
  }
}
