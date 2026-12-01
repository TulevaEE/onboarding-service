package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class SebFundConfirmationUploadTest {

  private static final Instant UPLOADED_AT = Instant.parse("2026-01-07T16:00:00Z");

  @Test
  void later_isTheUploadMadeLaterWhicheverKeySortsLater() {
    SebFundConfirmationUpload overwrittenFirstKey = upload("-001", UPLOADED_AT.plusSeconds(1));
    SebFundConfirmationUpload resentKey = upload("-002", UPLOADED_AT);

    assertThat(SebFundConfirmationUpload.later(overwrittenFirstKey, resentKey))
        .isSameAs(overwrittenFirstKey);
    assertThat(SebFundConfirmationUpload.later(resentKey, overwrittenFirstKey))
        .isSameAs(overwrittenFirstKey);
  }

  @Test
  void later_isTheUploadWhoseKeySortsLaterWhenBothWereMadeInTheSameSecond() {
    SebFundConfirmationUpload first = upload("-001", UPLOADED_AT);
    SebFundConfirmationUpload resent = upload("-002", UPLOADED_AT);

    assertThat(SebFundConfirmationUpload.later(first, resent)).isSameAs(resent);
    assertThat(SebFundConfirmationUpload.later(resent, first)).isSameAs(resent);
  }

  private static SebFundConfirmationUpload upload(String sequence, Instant uploadedAt) {
    return new SebFundConfirmationUpload(
        "seb-confirmations/DLA0000001" + sequence + ".pdf",
        uploadedAt,
        new SebFundConfirmation(
            TUK75,
            "DLA0000001",
            Instant.parse("2026-01-05T09:48:17Z"),
            LocalDate.of(2026, 1, 6),
            LocalDate.of(2026, 1, 9),
            "IE00BKPTWY98",
            BUY,
            new BigDecimal("1000.00"),
            new BigDecimal("12.4"),
            new BigDecimal("12400.00"),
            new BigDecimal("0.00"),
            new BigDecimal("12400.00")));
  }
}
