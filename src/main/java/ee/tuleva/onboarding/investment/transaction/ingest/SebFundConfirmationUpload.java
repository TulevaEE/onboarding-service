package ee.tuleva.onboarding.investment.transaction.ingest;

import static java.util.Comparator.comparing;

import java.time.Instant;
import java.util.Comparator;

record SebFundConfirmationUpload(String key, Instant uploadedAt, SebFundConfirmation confirmation) {

  private static final Comparator<SebFundConfirmationUpload> OLDEST_FIRST =
      comparing(SebFundConfirmationUpload::uploadedAt)
          .thenComparing(SebFundConfirmationUpload::key);

  static SebFundConfirmationUpload later(
      SebFundConfirmationUpload one, SebFundConfirmationUpload other) {
    return OLDEST_FIRST.compare(other, one) > 0 ? other : one;
  }

  String tradeReference() {
    return confirmation.tradeReference();
  }
}
