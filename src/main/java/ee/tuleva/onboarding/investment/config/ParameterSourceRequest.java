package ee.tuleva.onboarding.investment.config;

import ee.tuleva.onboarding.investment.config.ParameterChangeEvidence.Person;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record ParameterSourceRequest(
    @NotBlank @Size(max = 64) String parameter,
    @NotNull @Valid StatedSource source,
    @NotNull @Valid Evidence evidence) {

  private static final String SOMETHING_WRITTEN = "(?s).*\\S.*";

  public record StatedSource(
      @NotNull ParameterSourceType type,
      @NotBlank @Size(max = 500) String document,
      @Nullable @Size(max = 500) @Pattern(regexp = SOMETHING_WRITTEN) String point) {}

  public record Evidence(
      @NotBlank @Size(max = 200) String proposalId,
      @NotNull @Valid Person proposal,
      @NotEmpty @Size(max = ParameterChangeEvidence.MOST_APPROVALS)
          List<@NotNull @Valid Person> approvals) {

    public Evidence {
      approvals = List.copyOf(approvals);
    }
  }
}
