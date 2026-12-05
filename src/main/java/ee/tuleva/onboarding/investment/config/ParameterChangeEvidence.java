package ee.tuleva.onboarding.investment.config;

import static org.springframework.http.HttpStatus.FORBIDDEN;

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
import org.springframework.web.server.ResponseStatusException;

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
    if (!approvals.getLast().is(operator.email())) {
      throw forbidden("The person applying the change is not its last approver", operator);
    }
    if (approvals.stream().anyMatch(approval -> approval.is(proposal.email()))) {
      throw forbidden("The proposer approved their own change", operator);
    }
    if (approvals.stream()
            .map(approval -> approval.email().toLowerCase(Locale.ROOT))
            .distinct()
            .count()
        < approvals.size()) {
      throw forbidden("One person gave two approvals", operator);
    }
    if (approvals.size() < approvalsRequired) {
      throw forbidden(
          "The parameter's source needs more approvals: approvalsRequired=" + approvalsRequired,
          operator);
    }
  }

  private static ResponseStatusException forbidden(String description, StatedOperator operator) {
    return new ResponseStatusException(
        FORBIDDEN, description + ": operatorStatementId=" + operator.jti());
  }
}
