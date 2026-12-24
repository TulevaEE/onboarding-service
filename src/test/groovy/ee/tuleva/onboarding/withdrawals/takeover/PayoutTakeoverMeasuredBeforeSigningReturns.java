package ee.tuleva.onboarding.withdrawals.takeover;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration
public class PayoutTakeoverMeasuredBeforeSigningReturns {

  @Bean
  @Primary
  PayoutTakeoverExecutor payoutTakeoverExecutorFinishingBeforeSigningReturns() {
    return new PayoutTakeoverExecutor(PayoutTakeoverMeasuredBeforeSigningReturns::runToCompletion);
  }

  private static void runToCompletion(Runnable measurement) {
    try {
      Thread.ofPlatform().name("payout-takeover-test").start(measurement).join();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Payout takeover measurement interrupted", e);
    }
  }
}
