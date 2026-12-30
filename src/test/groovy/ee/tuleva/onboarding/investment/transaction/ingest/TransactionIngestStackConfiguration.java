package ee.tuleva.onboarding.investment.transaction.ingest;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  SebOpenTradeSource.class,
  SebExecutedPriceSource.class,
  SebTradeListLookup.class,
  SebPendingTransactionExtractor.class,
  SebClientNameToFundResolver.class,
  NavReportPositionLookup.class
})
public class TransactionIngestStackConfiguration {}
