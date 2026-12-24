package ee.tuleva.onboarding.investment.admin;

import static java.util.Objects.requireNonNullElse;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.MediaType.TEXT_PLAIN;

import ee.tuleva.onboarding.investment.report.publishing.InvestmentReportRefusedException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice(assignableTypes = InvestmentReportAdminController.class)
class InvestmentReportRefusalAdvice {

  @ExceptionHandler(InvestmentReportRefusedException.class)
  ResponseEntity<String> refuse(InvestmentReportRefusedException refusal) {
    var reason = requireNonNullElse(refusal.getMessage(), refusal.toString());
    log.info("Investment report refused: reason={}", reason);
    return ResponseEntity.status(CONFLICT).contentType(TEXT_PLAIN).body(reason);
  }
}
