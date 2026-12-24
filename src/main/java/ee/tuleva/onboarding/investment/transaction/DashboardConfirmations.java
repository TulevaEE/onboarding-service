package ee.tuleva.onboarding.investment.transaction;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

@NullMarked
public record DashboardConfirmations(
    @NotBlank String packageId,
    @NotNull @Positive Long packageVersion,
    @NotNull @Valid Confirmation first,
    @NotNull @Valid Confirmation second) {

  public record Confirmation(
      @NotBlank @Email String email, @NotBlank String name, @NotNull Instant at) {

    boolean isBy(String address) {
      return email.toLowerCase(Locale.ROOT).equals(address.toLowerCase(Locale.ROOT));
    }

    Map<String, Object> evidence() {
      return Map.of("email", email, "name", name, "at", at.toString());
    }
  }

  boolean secondIsBy(String address) {
    return second.isBy(address);
  }

  boolean givenByOnePerson() {
    return first.isBy(second.email());
  }

  Map<String, Object> evidence() {
    Map<String, Object> evidence = new LinkedHashMap<>();
    evidence.put("packageId", packageId);
    evidence.put("packageVersion", packageVersion);
    evidence.put("firstConfirmation", first.evidence());
    evidence.put("secondConfirmation", second.evidence());
    return evidence;
  }
}
