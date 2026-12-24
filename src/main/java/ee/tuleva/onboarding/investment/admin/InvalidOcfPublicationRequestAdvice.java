package ee.tuleva.onboarding.investment.admin;

import static java.util.Objects.requireNonNullElse;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.MediaType.TEXT_PLAIN;

import ee.tuleva.onboarding.investment.fees.ocf.InvalidOcfPublicationRequestException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice(assignableTypes = OcfPublicationAdminController.class)
class InvalidOcfPublicationRequestAdvice {

  @ExceptionHandler(InvalidOcfPublicationRequestException.class)
  ResponseEntity<String> refuse(InvalidOcfPublicationRequestException invalid) {
    var reason = requireNonNullElse(invalid.getMessage(), invalid.toString());
    log.info("OCF publication request invalid: reason={}", reason);
    return ResponseEntity.status(BAD_REQUEST).contentType(TEXT_PLAIN).body(reason);
  }
}
