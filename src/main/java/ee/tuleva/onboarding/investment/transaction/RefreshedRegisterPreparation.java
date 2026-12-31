package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresh;
import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresher;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class RefreshedRegisterPreparation {

  private final CostBasisRefresher costBasisRefresher;
  private final TransactionPreparationService preparationService;
  private final EntityManager entityManager;

  CommandOutcome process(TransactionCommand command) {
    CostBasisRefresh registerRefresh = costBasisRefresher.refresh(command.getFund());
    forgetEntitiesTheRefreshLoaded();
    return preparationService.processCommand(command, registerRefresh);
  }

  private void forgetEntitiesTheRefreshLoaded() {
    entityManager.clear();
  }
}
