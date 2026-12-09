package ee.tuleva.onboarding.investment.config;

import static org.springframework.http.HttpStatus.FORBIDDEN;

import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.investment.config.ParameterChangeEvidence.Person;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.springframework.web.server.ResponseStatusException;

final class Approvals {

  private Approvals() {}

  static void requireApprovedBy(
      Person proposal, List<Person> approvals, StatedOperator operator, int approvalsRequired) {
    var approvedBy = Stream.concat(Stream.of(proposal), approvals.stream()).toList();
    if (!approvedBy.getLast().is(operator.email())) {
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
    if (approvedBy.size() < approvalsRequired) {
      throw forbidden(
          "The change needs more approvals: approvalsRequired="
              + approvalsRequired
              + ", approvalsGiven="
              + approvedBy.size(),
          operator);
    }
  }

  private static ResponseStatusException forbidden(String description, StatedOperator operator) {
    return new ResponseStatusException(
        FORBIDDEN, description + ": operatorStatementId=" + operator.jti());
  }
}
