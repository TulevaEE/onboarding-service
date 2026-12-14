package ee.tuleva.onboarding.investment.config;

import static org.springframework.http.HttpStatus.CREATED;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

import ee.tuleva.onboarding.admin.StatedOperator;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/admin/investment-parameters")
@RequiredArgsConstructor
public class ParameterChangeController {

  private final ParameterChanges changes;

  @PostMapping("/versions")
  @ResponseStatus(CREATED)
  public ParameterChangeResponse version(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @Valid @RequestBody ParameterVersionRequest request) {
    return changes.version(request, required(statedOperator));
  }

  @PostMapping("/withdrawals")
  @ResponseStatus(CREATED)
  public ParameterChangeResponse withdraw(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @Valid @RequestBody ParameterWithdrawalRequest request) {
    return changes.withdraw(request, required(statedOperator));
  }

  @PostMapping("/unit-reconciliation-thresholds/versions")
  @ResponseStatus(CREATED)
  public ParameterChangeResponse unitReconciliationThreshold(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @Valid @RequestBody UnitReconciliationThresholdVersionRequest request) {
    return changes.unitReconciliationThreshold(request, required(statedOperator));
  }

  @PostMapping("/instrument-trading-exceptions/versions")
  @ResponseStatus(CREATED)
  public ParameterChangeResponse instrumentTradingException(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @Valid @RequestBody InstrumentTradingExceptionRequest request) {
    return changes.instrumentTradingException(request, required(statedOperator));
  }

  @PostMapping("/instrument-trading-exceptions/withdrawals")
  @ResponseStatus(CREATED)
  public ParameterChangeResponse instrumentTradingExceptionWithdrawal(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @Valid @RequestBody InstrumentTradingExceptionWithdrawalRequest request) {
    return changes.instrumentTradingExceptionWithdrawal(request, required(statedOperator));
  }

  static StatedOperator required(@Nullable StatedOperator statedOperator) {
    if (statedOperator == null) {
      throw new ResponseStatusException(
          UNAUTHORIZED, "Parameter changes need the dashboard's operator statement");
    }
    return statedOperator;
  }
}
