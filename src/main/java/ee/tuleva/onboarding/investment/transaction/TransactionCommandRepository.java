package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransactionCommandRepository extends JpaRepository<TransactionCommand, Long> {

  Optional<TransactionCommand> findByBatchId(Long batchId);

  List<TransactionCommand> findByStatus(CommandStatus status);

  long countByFundAndAsOfDateAndStatus(TulevaFund fund, LocalDate asOfDate, CommandStatus status);

  boolean existsByFundAndAsOfDateAndStatusAndSuggestedModeAndModeIsNullAndProcessedAtGreaterThan(
      TulevaFund fund,
      LocalDate asOfDate,
      CommandStatus status,
      SuggestedMode suggestedMode,
      Instant processedAfter);
}
