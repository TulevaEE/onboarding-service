package ee.tuleva.onboarding.populationregister;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

record PersonQueryRequest(
    @JsonProperty("isikukoodid") List<String> personalCodes,
    @JsonProperty("andmevaljad") DataFields dataFields,
    @JsonProperty("kontaktiLiigid") @JsonInclude(NON_EMPTY) List<String> contactTypes) {

  private static final String EMAIL_CONTACT_TYPE = "K8";
  private static final List<String> CONTACT_TYPE_FILTER_OMITTED = List.of();

  static PersonQueryRequest forIdentity(String personalCode) {
    return new PersonQueryRequest(
        List.of(personalCode), DataFields.identity(), CONTACT_TYPE_FILTER_OMITTED);
  }

  static PersonQueryRequest forIdentityWithEmail(String personalCode) {
    return new PersonQueryRequest(
        List.of(personalCode), DataFields.identityWithEmail(), List.of(EMAIL_CONTACT_TYPE));
  }

  static PersonQueryRequest forCustody(String personalCode) {
    return new PersonQueryRequest(
        List.of(personalCode), DataFields.custody(), CONTACT_TYPE_FILTER_OMITTED);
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
      return identity(EXCLUDED);
    }

    static DataFields identityWithEmail() {
      return identity(List.of("Liik", "Tekst", "Staatus"));
    }

    private static DataFields identity(List<String> contacts) {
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
          EXCLUDED,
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
