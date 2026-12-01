package ee.tuleva.onboarding.savings.fund.gift;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import(GiftLinkTokenLookup.class)
public class GiftJpaTestConfiguration {}
