package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresher;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class RefreshedRegisterPreparation {

  private final CostBasisRefresher costBasisRefresher;
  private final TransactionPreparationService preparationService;

  CommandOutcome process(TransactionCommand command) {
    return preparationService.processCommand(
        command, costBasisRefresher.refresh(command.getFund()));
  }
}
