package ee.tuleva.onboarding.withdrawals.takeover;

import ee.tuleva.onboarding.withdrawals.takeover.MandateBatchTakeoverCheck.MandateBatchTakeoverCheckBuilder;

interface SignalMeasurement {

  boolean fires();

  default boolean determinable() {
    return true;
  }

  default void recordIn(MandateBatchTakeoverCheckBuilder row) {}
}
