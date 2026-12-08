package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransactionBatchRepository
    extends JpaRepository<TransactionBatch, Long>, TransactionBatchLocking {

  Optional<TransactionBatch> findFirstByFundOrderByCreatedAtDesc(TulevaFund fund);

  List<TransactionBatch> findByFundAndStatusInAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
      TulevaFund fund, Collection<BatchStatus> statuses, Instant from, Instant until);
}
