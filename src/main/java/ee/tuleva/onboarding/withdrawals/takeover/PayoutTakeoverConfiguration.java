package ee.tuleva.onboarding.withdrawals.takeover;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(PayoutTakeoverProperties.class)
class PayoutTakeoverConfiguration {}
