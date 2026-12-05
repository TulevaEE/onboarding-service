package ee.tuleva.onboarding.investment.transaction;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record RegisterCorrectionResponse(
    long id,
    RegisterCorrectionKind kind,
    long orderId,
    @Nullable Long executionId,
    @Nullable LocalDate previousDate,
    @Nullable LocalDate correctedDate,
    String reason,
    String proposedBy,
    String approvedBy,
    String dashboardProposalId,
    Instant createdAt) {

  static RegisterCorrectionResponse of(RegisterCorrection correction) {
    return new RegisterCorrectionResponse(
        requireNonNull(correction.id()),
        correction.correctionKind(),
        correction.orderId(),
        correction.executionId(),
        correction.previousDate(),
        correction.correctedDate(),
        correction.reason(),
        correction.proposedBy(),
        correction.approvedBy(),
        correction.dashboardProposalId(),
        correction.createdAt());
  }
}
