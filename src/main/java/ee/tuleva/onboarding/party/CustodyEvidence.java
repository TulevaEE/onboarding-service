package ee.tuleva.onboarding.party;

import static ee.tuleva.onboarding.party.RecordedGuardianCitizenship.GUARDIAN_CITIZENSHIP;
import static ee.tuleva.onboarding.party.RecordedGuardianCitizenship.GUARDIAN_CITIZENSHIPS;
import static ee.tuleva.onboarding.party.RecordedGuardianCitizenship.GUARDIAN_PERSONAL_CODE;
import static java.util.Collections.unmodifiableMap;

import ee.tuleva.onboarding.populationregister.PersonWithFullCitizenships;
import ee.tuleva.onboarding.populationregister.PopulationRegisterPerson;
import ee.tuleva.onboarding.populationregister.PopulationRegisterResult;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

class CustodyEvidence {

  private static final String CUSTODY_VOUCHED_FOR_BY_GUARDIAN_LINK = "GUARDIAN_LINK";

  static Map<String, Object> of(
      CustodyVerification verification,
      String guardianPersonalCode,
      @Nullable PersonWithFullCitizenships guardian) {
    var evidence = new LinkedHashMap<String, Object>(verification.evidenceWithCitizenships());
    if (verification.isVerified()) {
      evidence.putAll(guardianEvidence(guardianPersonalCode, guardian));
    }
    return unmodifiableMap(evidence);
  }

  private static Map<String, Object> guardianEvidence(
      String guardianPersonalCode, @Nullable PersonWithFullCitizenships guardian) {
    var evidence = new LinkedHashMap<String, Object>();
    evidence.put(GUARDIAN_PERSONAL_CODE, guardianPersonalCode);
    if (guardian != null) {
      putIfKnown(evidence, GUARDIAN_CITIZENSHIP, guardian.person().citizenship());
      putIfKnown(evidence, GUARDIAN_CITIZENSHIPS, guardian.fullCitizenships());
    }
    return evidence;
  }

  private static void putIfKnown(
      Map<String, Object> evidence, String field, @Nullable Object value) {
    if (value != null) {
      evidence.put(field, value);
    }
  }

  static Map<String, Object> ofVerifiedGuardianLink(
      ParentChildLink guardianship,
      PopulationRegisterResult<PopulationRegisterPerson> wardResult,
      @Nullable PersonWithFullCitizenships guardian) {
    var evidence =
        new LinkedHashMap<String, Object>(
            ofGuardianLink(
                CUSTODY_VOUCHED_FOR_BY_GUARDIAN_LINK, guardianship, wardResult.messageId()));
    evidence.putAll(guardianEvidence(guardianship.getParentPersonalCode(), guardian));
    return CustodyVerification.withCitizenships(evidence, wardResult.data());
  }

  static Map<String, Object> ofGuardianLink(
      String outcome, ParentChildLink guardianship, UUID wardResponseMessageId) {
    var evidence = new LinkedHashMap<String, Object>();
    evidence.put("outcome", outcome);
    evidence.put("childPersonalCode", guardianship.getChildPersonalCode());
    evidence.put("guardianLinkId", guardianship.getId().toString());
    evidence.put("guardianLinkValidUntil", guardianship.getValidUntil().toString());
    evidence.put("childResponseMessageId", wardResponseMessageId.toString());
    return unmodifiableMap(evidence);
  }
}
