package ee.tuleva.onboarding.party;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record RegisterResidentLookup(
    List<String> citizenships,
    List<String> unmappedCitizenshipCodes,
    @Nullable String residenceCountry,
    UUID messageId) {}
