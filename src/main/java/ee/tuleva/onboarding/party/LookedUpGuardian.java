package ee.tuleva.onboarding.party;

import static jakarta.persistence.EnumType.STRING;

import ee.tuleva.onboarding.populationregister.CustodyRight;
import ee.tuleva.onboarding.populationregister.Guardian;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Enumerated;
import org.jspecify.annotations.Nullable;

@Embeddable
public record LookedUpGuardian(
    @Column(nullable = false) String guardianPersonalCode,
    @Enumerated(STRING) @Column(nullable = false) CustodyRight.Type custodyType,
    @Nullable String guardianFirstName,
    @Nullable String guardianLastName) {

  static LookedUpGuardian of(Guardian guardian) {
    String firstName = guardian.firstName();
    String lastName = guardian.lastName();
    boolean named =
        firstName != null && !firstName.isBlank() && lastName != null && !lastName.isBlank();
    return new LookedUpGuardian(
        guardian.personalCode(),
        guardian.custodyType(),
        named ? firstName : null,
        named ? lastName : null);
  }

  boolean isNamed() {
    return guardianFirstName != null && guardianLastName != null;
  }

  LookedUpGuardian withNameOf(LookedUpGuardian named) {
    return new LookedUpGuardian(
        guardianPersonalCode, custodyType, named.guardianFirstName(), named.guardianLastName());
  }
}
