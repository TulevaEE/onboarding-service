package ee.tuleva.onboarding.investment.transaction.ingest;

import java.time.Instant;

record SebFundConfirmationUpload(String key, Instant uploadedAt, SebFundConfirmation confirmation) {

  String tradeReference() {
    return confirmation.tradeReference();
  }
}
