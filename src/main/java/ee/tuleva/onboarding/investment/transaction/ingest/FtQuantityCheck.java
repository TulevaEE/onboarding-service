package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.FtVerificationStatus.ERROR;
import static ee.tuleva.onboarding.investment.transaction.FtVerificationStatus.OK;
import static ee.tuleva.onboarding.investment.transaction.FtVerificationStatus.PENDING_EXECUTION;
import static ee.tuleva.onboarding.investment.transaction.ingest.FtOrderSelection.withinQuantityTolerance;

import ee.tuleva.onboarding.investment.transaction.FtConfirmation;
import ee.tuleva.onboarding.investment.transaction.FtVerificationStatus;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@NullMarked
@Component
@RequiredArgsConstructor
class FtQuantityCheck {

  private final TransactionExecutionRepository executionRepository;
  private final SebListingsOfOrdersElsewhere listingsElsewhere;
  private final FtExecutionWait executionWait;

  FtVerificationStatus check(
      FtConfirmation confirmation, TransactionOrder order, Map<String, String> details) {
    boolean orderQuantityOk = checkOrderQuantity(confirmation, order, details);

    Optional<BigDecimal> executedQuantity = executedQuantity(order);
    if (executedQuantity.isEmpty()) {
      MissingExecution missing =
          listingsElsewhere
              .latestOf(order)
              .map(MissingExecution::listedElsewhereBySeb)
              .orElseGet(() -> executionWait.assess(confirmation.tradeDate()));
      if (missing.awaitsSebReport()) {
        details.putAll(missing.details());
        return orderQuantityOk ? PENDING_EXECUTION : ERROR;
      }
      executedQuantity = executedQuantity(order);
      if (executedQuantity.isEmpty()) {
        details.putAll(missing.details());
        return ERROR;
      }
    }

    boolean executedQuantityOk =
        checkExecutedQuantity(confirmation, executedQuantity.get(), details);
    Optional<String> listedElsewhere = listingsElsewhere.latestOf(order);
    listedElsewhere.ifPresent(listing -> details.put("sebListsElsewhere", listing));
    return orderQuantityOk && executedQuantityOk && listedElsewhere.isEmpty() ? OK : ERROR;
  }

  private static boolean checkOrderQuantity(
      FtConfirmation confirmation, TransactionOrder order, Map<String, String> details) {
    BigDecimal orderQuantity = order.getOrderQuantity();
    if (orderQuantity == null) {
      details.put("orderQuantityMissing", "order has no quantity");
      return false;
    }
    details.put("orderQuantity", orderQuantity.toPlainString());
    boolean orderQuantityOk = withinQuantityTolerance(confirmation.quantity(), orderQuantity);
    if (!orderQuantityOk) {
      details.put("orderQuantityMismatch", orderQuantity.toPlainString());
    }
    return orderQuantityOk;
  }

  private static boolean checkExecutedQuantity(
      FtConfirmation confirmation, BigDecimal executedQuantity, Map<String, String> details) {
    details.put("executedQuantity", executedQuantity.toPlainString());
    boolean executedQuantityOk = withinQuantityTolerance(confirmation.quantity(), executedQuantity);
    if (!executedQuantityOk) {
      details.put("executedQuantityMismatch", executedQuantity.toPlainString());
    }
    return executedQuantityOk;
  }

  private Optional<BigDecimal> executedQuantity(TransactionOrder order) {
    BigDecimal totalExecuted =
        executionRepository.findAllByOrderId(order.getId()).stream()
            .map(TransactionExecution::getExecutedQuantity)
            .filter(Objects::nonNull)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    return totalExecuted.signum() > 0 ? Optional.of(totalExecuted) : Optional.empty();
  }
}
