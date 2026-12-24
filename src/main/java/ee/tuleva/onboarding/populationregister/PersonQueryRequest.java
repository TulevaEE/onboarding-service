package ee.tuleva.onboarding.populationregister;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

record PersonQueryRequest(
    @JsonProperty("isikukoodid") List<String> personalCodes,
    @JsonProperty("andmevaljad") DataFields dataFields,
    @JsonProperty("kontaktiLiigid") @JsonInclude(NON_EMPTY) List<String> contactTypes,
    @JsonProperty("aadressiLiigid") @JsonInclude(NON_EMPTY) List<String> addressTypes,
    @JsonProperty("aadressiStaatused") @JsonInclude(NON_EMPTY) List<String> addressStatuses) {

  static final String RESIDENCE_ADDRESS_TYPE = "A1";
  static final String VALID_ADDRESS_STATUS = "AK1";

  private static final String EMAIL_CONTACT_TYPE = "K8";
  private static final List<String> FILTER_OMITTED = List.of();

  static PersonQueryRequest forIdentity(String personalCode) {
    return unfiltered(personalCode, DataFields.identity());
  }

  static PersonQueryRequest forIdentityWithEmail(String personalCode) {
    return new PersonQueryRequest(
        List.of(personalCode),
        DataFields.identityWithEmail(),
        List.of(EMAIL_CONTACT_TYPE),
        FILTER_OMITTED,
        FILTER_OMITTED);
  }

  static PersonQueryRequest forCustody(String personalCode) {
    return unfiltered(personalCode, DataFields.custody());
  }

  static PersonQueryRequest forIdentityWithResidence(String personalCode) {
    return new PersonQueryRequest(
        List.of(personalCode),
        DataFields.identityWithResidence(),
        FILTER_OMITTED,
        List.of(RESIDENCE_ADDRESS_TYPE),
        List.of(VALID_ADDRESS_STATUS));
  }

  private static PersonQueryRequest unfiltered(String personalCode, DataFields dataFields) {
    return new PersonQueryRequest(
        List.of(personalCode), dataFields, FILTER_OMITTED, FILTER_OMITTED, FILTER_OMITTED);
  }

  record DataFields(
      @JsonProperty("isikuandmed") List<String> personData,
      @JsonProperty("muudPerenimedDetail") List<String> previousSurnames,
      @JsonProperty("kodakondsused") List<String> citizenships,
      @JsonProperty("isikuAadressid") List<String> addresses,
      @JsonProperty("isikuKontaktid") List<String> contacts,
      @JsonProperty("dokumendid") List<String> documents,
      @JsonProperty("suhted") List<String> relationships,
      @JsonProperty("hooldusoigused") List<String> custodyRights) {

    private static final List<String> EXCLUDED = List.of();

    static DataFields identity() {
      return identity(EXCLUDED, EXCLUDED);
    }

    static DataFields identityWithEmail() {
      return identity(EXCLUDED, List.of("Liik", "Tekst", "Staatus"));
    }

    static DataFields identityWithResidence() {
      return identity(List.of("Riik", "Liik", "Staatus"), EXCLUDED);
    }

    private static DataFields identity(List<String> addresses, List<String> contacts) {
      return new DataFields(
          List.of(
              "Isikukood",
              "Eesnimi",
              "Perekonnanimi",
              "SynniKuupaev",
              "IsikuStaatus",
              "PohiKodakondsus"),
          EXCLUDED,
          List.of("Riik"),
          addresses,
          contacts,
          EXCLUDED,
          EXCLUDED,
          EXCLUDED);
    }

    static DataFields custody() {
      return new DataFields(
          List.of("Isikukood", "Eesnimi", "Perekonnanimi", "IsikuStaatus"),
          EXCLUDED,
          EXCLUDED,
          EXCLUDED,
          EXCLUDED,
          EXCLUDED,
          EXCLUDED,
          List.of(
              "Liik",
              "Staatus",
              "HooldusoigusAlgus",
              "TeineIsikIsikukood",
              "TeineIsikOlek",
              "TeineIsikEesnimi",
              "TeineIsikPerenimi"));
    }
  }
}
