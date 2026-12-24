package ee.tuleva.onboarding.investment.check.health;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface UnitReconciliationThresholdRepository
    extends JpaRepository<UnitReconciliationThreshold, Long> {

  Optional<UnitReconciliationThreshold>
      findFirstByFundCodeAndEffectiveDateLessThanEqualOrderByEffectiveDateDescIdDesc(
          TulevaFund fundCode, LocalDate date);

  default Optional<UnitReconciliationThreshold> inForceOn(TulevaFund fund, LocalDate date) {
    return findFirstByFundCodeAndEffectiveDateLessThanEqualOrderByEffectiveDateDescIdDesc(
        fund, date);
  }
}
