package ee.tuleva.onboarding.investment.transaction;

import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice(assignableTypes = RegisterCorrectionController.class)
class RegisterCorrectionRefusalAdvice {

  @ExceptionHandler(RegisterCorrectionRefusedException.class)
  ResponseEntity<Map<String, String>> refuse(RegisterCorrectionRefusedException refusal) {
    log.info(
        "Register correction refused: refusal={}, reason={}",
        refusal.getRefusal(),
        refusal.getMessage());
    return ResponseEntity.status(refusal.getRefusal().status())
        .body(
            Map.of(
                "refusal",
                refusal.getRefusal().name(),
                "error",
                String.valueOf(refusal.getMessage())));
  }
}
