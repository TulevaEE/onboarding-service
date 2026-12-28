package ee.tuleva.onboarding.party.admin;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

record StoredCitizenshipsRequest(@NotEmpty @Size(max = 1000) List<String> personalCodes) {}
