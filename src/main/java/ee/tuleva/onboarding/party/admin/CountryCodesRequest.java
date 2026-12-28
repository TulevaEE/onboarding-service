package ee.tuleva.onboarding.party.admin;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

record CountryCodesRequest(@NotEmpty @Size(max = 1000) List<@NotNull String> codes) {}
