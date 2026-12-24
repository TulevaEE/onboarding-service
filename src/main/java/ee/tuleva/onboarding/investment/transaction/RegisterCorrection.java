package ee.tuleva.onboarding.investment.transaction;

import java.time.Instant;
import java.time.LocalDate;
import lombok.Builder;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@Builder(toBuilder = true)
@NullMarked
public record RegisterCorrection(
    @Nullable Long id,
    RegisterCorrectionKind correctionKind,
    long orderId,
    @Nullable Long executionId,
    @Nullable LocalDate previousDate,
    @Nullable LocalDate correctedDate,
    String reason,
    String proposedBy,
    String proposedByName,
    Instant proposedAt,
    String approvedBy,
    String approvedByName,
    Instant approvedAt,
    String dashboardProposalId,
    String operatorStatementId,
    Instant createdAt) {}
