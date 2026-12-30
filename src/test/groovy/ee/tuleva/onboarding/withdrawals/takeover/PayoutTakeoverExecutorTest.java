package ee.tuleva.onboarding.withdrawals.takeover;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class PayoutTakeoverExecutorTest {

  @Test
  void springBootStillConfiguresItsOwnTaskExecutorBesideThePayoutTakeoverOne() {
    new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
        .withUserConfiguration(PayoutTakeoverConfiguration.class, PayoutTakeoverExecutor.class)
        .withPropertyValues(
            "payout-takeover.contact-changed-within=36h",
            "payout-takeover.new-iban-within=45d",
            "payout-takeover.large-payout-percentage-above=60",
            "payout-takeover.signals-that-hold=3",
            "payout-takeover.check-timeout=5s",
            "payout-takeover.threads=1",
            "payout-takeover.queue-capacity=1")
        .run(
            context ->
                assertThat(context)
                    .hasSingleBean(PayoutTakeoverExecutor.class)
                    .hasBean("applicationTaskExecutor"));
  }
}
