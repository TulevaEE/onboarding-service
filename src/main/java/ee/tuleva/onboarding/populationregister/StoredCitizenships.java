package ee.tuleva.onboarding.populationregister;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record StoredCitizenships(
    String personalCode, List<String> citizenships, UUID messageId, Instant answeredAt) {}
