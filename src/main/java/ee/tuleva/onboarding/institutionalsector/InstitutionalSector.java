package ee.tuleva.onboarding.institutionalsector;

import org.jspecify.annotations.Nullable;

record InstitutionalSector(
    String registryCode,
    String esaSector,
    String eestiPankClientIdentifier,
    @Nullable String eestiPankAdditionalIdentifier) {}
