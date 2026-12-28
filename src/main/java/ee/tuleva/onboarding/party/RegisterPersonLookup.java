package ee.tuleva.onboarding.party;

import java.util.List;
import java.util.UUID;

public record RegisterPersonLookup(
    List<String> citizenships, List<String> unmappedCitizenshipCodes, UUID messageId) {}
