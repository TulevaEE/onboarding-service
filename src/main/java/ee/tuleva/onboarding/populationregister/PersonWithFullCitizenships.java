package ee.tuleva.onboarding.populationregister;

import java.util.List;
import org.jspecify.annotations.Nullable;

public record PersonWithFullCitizenships(
    PopulationRegisterPerson person, @Nullable List<String> fullCitizenships) {}
