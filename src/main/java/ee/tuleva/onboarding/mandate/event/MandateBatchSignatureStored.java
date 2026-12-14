package ee.tuleva.onboarding.mandate.event;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.batch.MandateBatch;
import ee.tuleva.onboarding.user.User;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

public record MandateBatchSignatureStored(
    User user,
    MandateBatch mandateBatch,
    Locale locale,
    Instant signedAt,
    @Nullable ClientOrigin signedFrom) {

  public @Nullable Long mandateBatchId() {
    return mandateBatch.getId();
  }

  public List<Mandate> mandates() {
    return mandateBatch.getMandates();
  }
}
