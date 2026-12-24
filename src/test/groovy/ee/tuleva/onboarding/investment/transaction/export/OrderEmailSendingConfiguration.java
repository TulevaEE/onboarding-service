package ee.tuleva.onboarding.investment.transaction.export;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  CustodianOrderEmailSender.class,
  CustodianOrderMessageFactory.class,
  CustodianOrderEmailNotifier.class,
  OrderEmailAlertRows.class,
  OrderEmailLedger.class
})
public class OrderEmailSendingConfiguration {}
