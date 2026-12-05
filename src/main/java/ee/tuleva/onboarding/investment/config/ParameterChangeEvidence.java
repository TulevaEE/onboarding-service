package ee.tuleva.onboarding.investment.config;

import ee.tuleva.onboarding.admin.StatedOperator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

public record ParameterChangeEvidence(
    @NotBlank @Size(max = 200) String proposalId,
    @NotNull @Size(max = LONGEST_REASON) @Pattern(regexp = AT_LEAST_THREE_NON_BLANK_CHARACTERS)
        String reason,
    @NotNull @Valid ChangeSource changeSource,
    @NotNull @Valid Person proposal,
    @NotEmpty @Size(max = MOST_APPROVALS) List<@NotNull @Valid Person> approvals) {

  static final int LONGEST_REASON = 1000;
  static final int MOST_APPROVALS = 2;
  static final String AT_LEAST_THREE_NON_BLANK_CHARACTERS = "(?s)(\\s*\\S){3}.*";

  public ParameterChangeEvidence {
    approvals = List.copyOf(approvals);
  }

  public enum ChangeSourceType {
    DECISION,
    CONTRACT,
    DOCUMENT
  }

  public record ChangeSource(@NotNull ChangeSourceType type, @NotBlank String reference) {}

  public record Person(@NotBlank @Email String email, @NotBlank String name, @NotNull Instant at) {

    boolean is(String address) {
      return email.toLowerCase(Locale.ROOT).equals(address.toLowerCase(Locale.ROOT));
    }
  }

  void requireApprovedBy(StatedOperator operator, int approvalsRequired) {
    Approvals.requireApprovedBy(proposal, approvals, operator, approvalsRequired);
  }
}
