package ee.tuleva.onboarding.savings;

import static ee.tuleva.onboarding.currency.Currency.EUR;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.*;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.currency.Currency;
import ee.tuleva.onboarding.kyb.RegistryCodeValidator;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.personalcode.PersonalCodeValidator;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import lombok.Builder;
import lombok.ToString;
import lombok.Value;
import org.jspecify.annotations.Nullable;

@Value
@Builder(toBuilder = true)
public class SavingFundPayment {
  UUID id;
  @ToString.Exclude @Nullable PartyId partyId;

  BigDecimal amount;
  @Builder.Default Currency currency = EUR;

  @ToString.Exclude String description;
  @ToString.Exclude @Nullable String remitterIban;
  @ToString.Exclude @Nullable String remitterName;
  @ToString.Exclude @Nullable String remitterIdCode;
  @ToString.Exclude @Nullable String beneficiaryIban;
  @ToString.Exclude @Nullable String beneficiaryName;
  @ToString.Exclude @Nullable String beneficiaryIdCode;

  @Nullable String externalId;
  @Nullable String endToEndId;

  Instant createdAt;
  @Nullable Instant receivedBefore;

  @Builder.Default Status status = CREATED;

  @Nullable Instant statusChangedAt;
  @Nullable Instant cancelledAt;

  @ToString.Exclude @Nullable String returnReason;

  @Nullable Boolean thirdPartyDeposit;

  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");
  private static final PersonalCodeValidator PERSONAL_CODES = new PersonalCodeValidator();
  private static final RegistryCodeValidator REGISTRY_CODES = new RegistryCodeValidator();

  @Nullable
  public LocalDate bookingDate() {
    return receivedBefore == null ? null : receivedBefore.atZone(ESTONIAN_ZONE).toLocalDate();
  }

  public LocalDate bookingDateOrThrow() {
    return requireNonNull(bookingDate(), "Missing receivedBefore: paymentId=" + id);
  }

  public boolean isDueForReservationBy(Instant cutoff) {
    return cancelledAt == null && receivedBefore != null && receivedBefore.isBefore(cutoff);
  }

  public boolean hasKeptStatusSince(Instant moment) {
    return statusChangedAt != null && statusChangedAt.isBefore(moment);
  }

  public boolean isUnconfirmedSince(Instant cutoff) {
    return status == CREATED && createdAt.isBefore(cutoff);
  }

  public @Nullable Boolean paidByUnitHolder() {
    if (thirdPartyDeposit != null) {
      return !thirdPartyDeposit;
    }
    if (remitterIdCode == null || partyId == null || !isEstonianIdCode(remitterIdCode)) {
      return null;
    }
    return remitterIdCode.equals(partyId.code());
  }

  private static boolean isEstonianIdCode(String idCode) {
    return PERSONAL_CODES.isValid(idCode) || REGISTRY_CODES.isValid(idCode);
  }

  public enum Status {
    CREATED,
    RECEIVED,
    VERIFIED,
    RESERVED,
    ISSUED,
    PROCESSED,
    FROZEN,
    TO_BE_RETURNED,
    RETURNED,
  }
}
