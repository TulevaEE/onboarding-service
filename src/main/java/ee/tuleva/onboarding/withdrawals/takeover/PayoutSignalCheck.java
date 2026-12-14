package ee.tuleva.onboarding.withdrawals.takeover;

interface PayoutSignalCheck {

  SignalMeasurement measure(SignedPayoutBatch batch);
}
