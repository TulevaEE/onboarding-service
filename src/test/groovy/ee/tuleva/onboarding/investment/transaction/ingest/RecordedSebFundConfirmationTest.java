package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class RecordedSebFundConfirmationTest {

  private static final Instant UPLOADED_AT = Instant.parse("2026-01-07T16:00:00Z");

  @Test
  void isALaterUploadOf_holdsForAnUploadMadeAfterTheRecordedOne() {
    assertThat(
            confirmation("DLA0000001", "-001", UPLOADED_AT.plusSeconds(1))
                .isALaterUploadOf(confirmation("DLA0000001", "-002", UPLOADED_AT)))
        .isTrue();
  }

  @Test
  void isALaterUploadOf_doesNotHoldForAnUploadMadeBeforeTheRecordedOne() {
    assertThat(
            confirmation("DLA0000001", "-002", UPLOADED_AT.minusSeconds(1))
                .isALaterUploadOf(confirmation("DLA0000001", "-001", UPLOADED_AT)))
        .isFalse();
  }

  @Test
  void isALaterUploadOf_doesNotHoldForTheRecordedUploadItself() {
    assertThat(
            confirmation("DLA0000001", "-001", UPLOADED_AT)
                .isALaterUploadOf(confirmation("DLA0000001", "-001", UPLOADED_AT)))
        .isFalse();
  }

  @Test
  void isALaterUploadOf_doesNotHoldForAnotherTradesUpload() {
    assertThat(
            confirmation("DLA0000002", "-001", UPLOADED_AT.plusSeconds(1))
                .isALaterUploadOf(confirmation("DLA0000001", "-001", UPLOADED_AT)))
        .isFalse();
  }

  private static RecordedSebFundConfirmation confirmation(
      String reference, String sequence, Instant uploadedAt) {
    return new RecordedSebFundConfirmation(
        reference,
        TUK75,
        "IE00BKPTWY98",
        BUY,
        Instant.parse("2026-01-05T09:48:17Z"),
        LocalDate.of(2026, 1, 6),
        "seb-confirmations/" + reference + sequence + ".pdf",
        uploadedAt);
  }
}
