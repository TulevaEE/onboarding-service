package ee.tuleva.onboarding.investment.transaction;

import static org.springframework.http.HttpStatus.CREATED;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

import ee.tuleva.onboarding.admin.StatedOperator;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
@NullMarked
public class RegisterCorrectionController {

  private final RegisterCorrections corrections;

  @PostMapping("/transaction-orders/{orderId}/missing-execution")
  @ResponseStatus(CREATED)
  public RegisterCorrectionResponse recordMissingExecution(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @PathVariable long orderId,
      @Valid @RequestBody MissingExecutionRequest request) {
    var approver = required(statedOperator);
    log.info(
        "Register correction asked: kind=MISSING_EXECUTION, orderId={}, proposalId={}, actor={}",
        orderId,
        request.approval().proposalId(),
        approver.jti());
    return RegisterCorrectionResponse.of(
        corrections.recordMissingExecution(orderId, request, approver));
  }

  @PostMapping("/transaction-executions/{executionId}/expected-settlement-date")
  @ResponseStatus(CREATED)
  public RegisterCorrectionResponse correctExpectedSettlementDate(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @PathVariable long executionId,
      @Valid @RequestBody SettlementDateCorrectionRequest request) {
    var approver = required(statedOperator);
    log.info(
        "Register correction asked: kind=EXPECTED_SETTLEMENT_DATE, executionId={}, proposalId={},"
            + " actor={}",
        executionId,
        request.approval().proposalId(),
        approver.jti());
    return RegisterCorrectionResponse.of(
        corrections.correctExpectedSettlementDate(executionId, request, approver));
  }

  @PostMapping("/transaction-orders/{orderId}/actual-settlement-date")
  @ResponseStatus(CREATED)
  public RegisterCorrectionResponse correctActualSettlementDate(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @PathVariable long orderId,
      @Valid @RequestBody SettlementDateCorrectionRequest request) {
    var approver = required(statedOperator);
    log.info(
        "Register correction asked: kind=ACTUAL_SETTLEMENT_DATE, orderId={}, proposalId={},"
            + " actor={}",
        orderId,
        request.approval().proposalId(),
        approver.jti());
    return RegisterCorrectionResponse.of(
        corrections.correctActualSettlementDate(orderId, request, approver));
  }

  private static StatedOperator required(@Nullable StatedOperator statedOperator) {
    if (statedOperator == null) {
      throw new ResponseStatusException(
          UNAUTHORIZED, "Register corrections come only with an operator statement");
    }
    return statedOperator;
  }
}
