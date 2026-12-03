package ee.tuleva.onboarding.savings.fund.admin;

import static java.util.Objects.requireNonNullElse;
import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.MediaType.TEXT_PLAIN;

import ee.tuleva.onboarding.savings.fund.nav.NavReleaseEmailFailedException;
import ee.tuleva.onboarding.savings.fund.nav.NavReleaseRefusedException;
import java.util.NoSuchElementException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice(assignableTypes = NavReleaseAdminController.class)
class NavReleaseRefusalAdvice {

  @ExceptionHandler(NoSuchElementException.class)
  ResponseEntity<String> notFound(NoSuchElementException refusal) {
    return refuse(NOT_FOUND, refusal);
  }

  @ExceptionHandler(NavReleaseRefusedException.class)
  ResponseEntity<String> refused(NavReleaseRefusedException refusal) {
    return refuse(CONFLICT, refusal);
  }

  @ExceptionHandler(NavReleaseEmailFailedException.class)
  ResponseEntity<String> emailFailed(NavReleaseEmailFailedException refusal) {
    return refuse(BAD_GATEWAY, refusal);
  }

  private static ResponseEntity<String> refuse(HttpStatus status, RuntimeException refusal) {
    var reason = requireNonNullElse(refusal.getMessage(), refusal.toString());
    log.info("Admin NAV release refused: status={}, reason={}", status.value(), reason);
    return ResponseEntity.status(status).contentType(TEXT_PLAIN).body(reason);
  }
}
