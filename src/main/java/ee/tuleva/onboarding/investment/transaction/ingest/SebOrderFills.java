package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.investment.transaction.OrderFills;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class SebOrderFills implements OrderFills {

  private final QuantityAmountValidator quantityAmountValidator;
  private final TransactionMatchingPolicy matchingPolicy;

  @Override
  public boolean isShortFilled(TransactionOrder order, List<TransactionExecution> executions) {
    return quantityAmountValidator.isShortFill(order, executions, matchingPolicy.current());
  }
}
