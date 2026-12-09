package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransactionCommandRepository extends JpaRepository<TransactionCommand, Long> {

  List<TransactionCommand> findByStatus(CommandStatus status);

  long countByFundAndAsOfDateAndStatus(TulevaFund fund, LocalDate asOfDate, CommandStatus status);
}
