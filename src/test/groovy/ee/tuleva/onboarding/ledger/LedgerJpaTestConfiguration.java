package ee.tuleva.onboarding.ledger;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  GeneralLedgerStackConfiguration.class,
  SavingsFundLedgerStackConfiguration.class,
  EpisUnitCountLedgerRecorder.class,
  FundBankLedger.class,
  ReversedBankEntries.class,
  NavFeeAccrualLedger.class,
  NavLedgerRepository.class,
  RegistrarCashFlowRepository.class,
  SavingsFundUnits.class,
  TradeSettlementBookings.class
})
public class LedgerJpaTestConfiguration {}
