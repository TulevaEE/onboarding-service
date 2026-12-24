package ee.tuleva.onboarding.savings.fund.redemption;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

import ee.tuleva.onboarding.error.response.ErrorsResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice(assignableTypes = RedemptionController.class)
class RedemptionRefusalAdvice {

  private static final String INSUFFICIENT_UNITS = "redemption.units.insufficient";

  @ExceptionHandler(InsufficientFundUnitsException.class)
  @ResponseStatus(BAD_REQUEST)
  ErrorsResponse refuseInsufficientUnits(InsufficientFundUnitsException refusal) {
    log.info("Redemption refused: code={}, error={}", INSUFFICIENT_UNITS, refusal.getMessage());
    return ErrorsResponse.ofSingleError(
        INSUFFICIENT_UNITS, "The redemption asks for more fund units than are available");
  }
}
