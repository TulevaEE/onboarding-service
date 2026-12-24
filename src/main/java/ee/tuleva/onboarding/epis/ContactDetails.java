package ee.tuleva.onboarding.epis;

import static ee.tuleva.onboarding.epis.ContactDetails.LanguagePreferenceType.EST;

import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.country.Country;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ContactDetails implements Person {

  private String firstName;
  private String lastName;
  private String personalCode;
  @Nullable private Instant lastUpdateDate;
  private String country;
  @Builder.Default private LanguagePreferenceType languagePreference = EST;
  @Builder.Default private String noticeNeeded = "Y"; // boolean { 'Y', 'N' }
  @Nullable private String email;
  @Nullable private String phoneNumber;
  private String pensionAccountNumber;
  private List<Distribution> thirdPillarDistribution;
  private String activeSecondPillarFundIsin;
  private String activeSecondPillarFundPik;
  private boolean isSecondPillarActive;
  private boolean isThirdPillarActive;
  @Nullable private Instant secondPillarOpenDate;
  @Nullable private Instant secondPillarJoinDate;
  @Nullable private Instant thirdPillarInitDate;
  @Nullable private PaymentRates secondPillarPaymentRates;

  @Nullable private List<ContributionPeriod> secondPillarContributionPeriods;

  public boolean hasJoinedSecondPillar() {
    return isSecondPillarActive || secondPillarJoinDate != null;
  }

  public boolean hasPensionAccount() {
    return pensionAccountNumber != null && !pensionAccountNumber.isBlank();
  }

  public Country getAddress() {
    return Country.builder().countryCode(country).build();
  }

  public ContactDetails setAddress(Country address) {
    country = address.getCountryCode();
    return this;
  }

  public enum LanguagePreferenceType {
    EST,
    RUS,
    ENG
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class PaymentRates {
    @Nullable private Integer current;
    @Nullable private Integer pending;
  }

  public record ContributionPeriod(
      ContributionStatus status, LocalDate startDate, @Nullable LocalDate endDate) {}

  public enum ContributionStatus {
    CONTRIBUTING,
    CONTRIBUTING_WITHOUT_ACCOUNT,
    NOT_CONTRIBUTING,
    PAUSED
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Distribution {
    private String activeThirdPillarFundIsin;
    private BigDecimal percentage;
  }
}
