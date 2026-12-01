package ee.tuleva.onboarding.investment.transaction;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import(UnitReceivableReader.class)
public class TransactionStackConfiguration {}
