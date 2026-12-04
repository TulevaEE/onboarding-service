package ee.tuleva.onboarding.investment.transaction.ingest;

import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface OrderEmailCopyRepository extends JpaRepository<OrderEmailCopy, Long> {

  @Query("SELECT c.gmailId FROM OrderEmailCopy c")
  Set<String> findAllGmailIds();
}
