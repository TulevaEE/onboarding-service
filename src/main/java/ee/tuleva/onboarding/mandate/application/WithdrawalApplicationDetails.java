package ee.tuleva.onboarding.mandate.application;

import static ee.tuleva.onboarding.applicationtype.ApplicationType.*;

import ee.tuleva.onboarding.applicationtype.ApplicationType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import lombok.Builder;
import lombok.Data;
import org.jspecify.annotations.Nullable;

@Data
@Builder
public class WithdrawalApplicationDetails implements ApplicationDetails {

  private final @Nullable String depositAccountIBAN;
  private final Instant cancellationDeadline;
  private final LocalDate fulfillmentDate;
  private final ApplicationType type;

  public WithdrawalApplicationDetails(
      @Nullable String depositAccountIBAN,
      Instant cancellationDeadline,
      LocalDate fulfillmentDate,
      ApplicationType type) {
    validate(type);
    this.depositAccountIBAN = depositAccountIBAN;
    this.cancellationDeadline = cancellationDeadline;
    this.fulfillmentDate = fulfillmentDate;
    this.type = type;
  }

  private void validate(ApplicationType type) {
    if (type == null || !type.isWithdrawal()) {
      throw new IllegalArgumentException("Invalid ApplicationType: type=" + type);
    }
  }

  @Override
  public Integer getPillar() {
    Set<ApplicationType> thirdPillarApplicationTypes =
        Set.of(WITHDRAWAL_THIRD_PILLAR, FUND_PENSION_OPENING_THIRD_PILLAR);
    return thirdPillarApplicationTypes.contains(type) ? 3 : 2;
  }
}
