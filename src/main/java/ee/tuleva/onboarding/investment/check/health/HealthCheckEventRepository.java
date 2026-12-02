package ee.tuleva.onboarding.investment.check.health;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface HealthCheckEventRepository extends JpaRepository<HealthCheckEvent, Long> {

  List<HealthCheckEvent> findByFundAndCheckDate(TulevaFund fund, LocalDate checkDate);

  List<HealthCheckEvent> findTop2ByFundAndCheckDateAndCheckTypeOrderByCreatedAtDesc(
      TulevaFund fund, LocalDate checkDate, HealthCheckType checkType);

  Optional<HealthCheckEvent> findTopByFundAndCheckDateAndCheckTypeOrderByCreatedAtDesc(
      TulevaFund fund, LocalDate checkDate, HealthCheckType checkType);

  boolean existsByFundAndCheckDateAndCreatedAtAfter(
      TulevaFund fund, LocalDate checkDate, Instant createdAt);
}
