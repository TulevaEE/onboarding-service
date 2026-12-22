package ee.tuleva.onboarding.populationregister;

import org.jspecify.annotations.Nullable;

public record ResidentPerson(PopulationRegisterPerson person, @Nullable String residenceCountry) {}
