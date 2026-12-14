package ee.tuleva.onboarding.withdrawals.takeover;

import org.springframework.data.repository.CrudRepository;

interface MandateBatchTakeoverCheckRepository
    extends CrudRepository<MandateBatchTakeoverCheck, Long> {}
