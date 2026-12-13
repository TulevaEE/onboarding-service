package ee.tuleva.onboarding.withdrawals.takeover;

import ee.tuleva.onboarding.auth.ClientOrigin;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

class SignedPayoutBatchFixture {

  static final Instant SIGNED_AT = Instant.parse("2026-11-20T10:00:00Z");
  static final String SIGNER_PERSONAL_CODE = "38888888888";
  static final ClientOrigin SIGNED_FROM_ESTONIA =
      new ClientOrigin("192.0.2.10", "EE", "Mozilla/5.0 (test)");

  static SignedPayoutBatch.SignedPayoutBatchBuilder aSignedPayoutBatch() {
    return SignedPayoutBatch.builder()
        .mandateBatchId(1L)
        .userId(1L)
        .personalCode(SIGNER_PERSONAL_CODE)
        .signedAt(SIGNED_AT)
        .signedFrom(SIGNED_FROM_ESTONIA)
        .locale(Locale.of("et"))
        .partialWithdrawals(Map.of())
        .payoutIbanByMandateId(Map.of());
  }

  private SignedPayoutBatchFixture() {}
}
