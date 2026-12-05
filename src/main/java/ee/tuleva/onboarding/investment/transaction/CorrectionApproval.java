package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.transaction.DashboardConfirmations.Confirmation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NullMarked;

@NullMarked
public record CorrectionApproval(
    @NotBlank @Size(max = 100) String proposalId,
    @NotNull @Valid Confirmation proposedBy,
    @NotNull @Valid Confirmation approvedBy) {

  boolean isApprovedBy(String address) {
    return approvedBy.isBy(address);
  }

  boolean givenByOnePerson() {
    return proposedBy.isBy(approvedBy.email());
  }
}
