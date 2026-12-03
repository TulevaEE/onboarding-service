package ee.tuleva.onboarding.investment.transaction;

import java.util.List;

public interface OrderFills {

  boolean isShortFilled(TransactionOrder order, List<TransactionExecution> executions);
}
