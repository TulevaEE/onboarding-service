package ee.tuleva.onboarding.investment.transaction.portfolio;

import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class CostBasisCalculator {

  private static final int AVG_UNIT_COST_SCALE = 8;
  private static final int TOTAL_COST_SCALE = 2;
  private static final int QUANTITY_SCALE = 4;

  public PortfolioCostBasis calculate(
      Optional<PriorPosition> prior,
      List<ExecutionEvent> executions,
      String fundIsin,
      String instrumentIsin,
      LocalDate asOfDate) {
    BigDecimal priorQty = prior.map(PriorPosition::quantity).orElse(BigDecimal.ZERO);

    BigDecimal qty = priorQty;
    BigDecimal totalCost =
        prior
            .map(position -> costCarriedIn(position, fundIsin, instrumentIsin, asOfDate))
            .orElse(BigDecimal.ZERO);

    for (ExecutionEvent event : executions) {
      BigDecimal execQty =
          requirePositive(event.quantity(), "quantity", fundIsin, instrumentIsin, asOfDate);

      if (event.side() == TransactionType.BUY) {
        // Commission excluded to match legacy AppScript Portfolio_History; see remaining-tasks.md
        // F.7 for FI-practice divergence note
        BigDecimal execPrice =
            requirePositive(event.unitPrice(), "unitPrice", fundIsin, instrumentIsin, asOfDate);
        totalCost = totalCost.add(execQty.multiply(execPrice));
        qty = qty.add(execQty);
      } else {
        if (execQty.compareTo(qty) > 0) {
          throw new CostBasisOversellException(fundIsin, instrumentIsin, asOfDate, qty, execQty);
        }
        BigDecimal remainingQty = qty.subtract(execQty);
        totalCost = costOfTheUnitsKept(totalCost, qty, remainingQty);
        qty = remainingQty;
      }
    }

    BigDecimal avg =
        qty.signum() == 0
            ? BigDecimal.ZERO
            : totalCost.divide(qty, AVG_UNIT_COST_SCALE, RoundingMode.HALF_UP);

    return PortfolioCostBasis.builder()
        .fundIsin(fundIsin)
        .instrumentIsin(instrumentIsin)
        .asOfDate(asOfDate)
        .quantity(qty.setScale(QUANTITY_SCALE, RoundingMode.HALF_UP))
        .avgUnitCost(avg.setScale(AVG_UNIT_COST_SCALE, RoundingMode.HALF_UP))
        .totalCost(totalCost.setScale(TOTAL_COST_SCALE, RoundingMode.HALF_UP))
        .deltaQuantity(qty.subtract(priorQty).setScale(QUANTITY_SCALE, RoundingMode.HALF_UP))
        .source("DERIVED")
        .build();
  }

  private static BigDecimal costCarriedIn(
      PriorPosition prior, String fundIsin, String instrumentIsin, LocalDate asOfDate) {
    if (prior.quantity().signum() == 0) {
      return BigDecimal.ZERO;
    }
    if (prior.totalCost().signum() < 0) {
      log.warn(
          "Negative prior totalCost clamped to zero: fundIsin={}, instrumentIsin={}, asOfDate={},"
              + " quantity={}, totalCost={}",
          fundIsin,
          instrumentIsin,
          asOfDate,
          prior.quantity(),
          prior.totalCost());
      return BigDecimal.ZERO;
    }
    return prior.totalCost();
  }

  private static BigDecimal costOfTheUnitsKept(
      BigDecimal totalCost, BigDecimal heldQty, BigDecimal remainingQty) {
    if (remainingQty.signum() == 0) {
      return BigDecimal.ZERO;
    }
    return totalCost.multiply(remainingQty).divide(heldQty, MathContext.DECIMAL128);
  }

  private static BigDecimal requirePositive(
      @Nullable BigDecimal value,
      String field,
      String fundIsin,
      String instrumentIsin,
      LocalDate asOfDate) {
    if (value == null || value.signum() <= 0) {
      throw new IllegalStateException(
          String.format(
              "Cost-basis execution has non-positive %s: fund=%s, isin=%s, asOfDate=%s, value=%s",
              field, fundIsin, instrumentIsin, asOfDate, value));
    }
    return value;
  }

  public record PriorPosition(BigDecimal quantity, BigDecimal totalCost) {

    public static PriorPosition from(PortfolioCostBasis row) {
      return new PriorPosition(row.getQuantity(), row.getTotalCost());
    }

    public static PriorPosition from(PortfolioBaselineEntry entry) {
      return new PriorPosition(entry.getQuantity(), entry.totalCost());
    }
  }

  public record ExecutionEvent(
      TransactionType side,
      @Nullable BigDecimal quantity,
      @Nullable BigDecimal unitPrice,
      @Nullable BigDecimal commission) {

    public static ExecutionEvent of(TransactionExecution execution, TransactionType side) {
      return new ExecutionEvent(
          side,
          execution.getExecutedQuantity(),
          execution.getUnitPrice(),
          execution.getCommissionAmount());
    }
  }
}
