package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.NOT_APPROVED_BY_THE_STATED_OPERATOR;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.PROPOSAL_ALREADY_APPLIED;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.PROPOSED_AND_APPROVED_BY_ONE_PERSON;

import ee.tuleva.onboarding.admin.StatedOperator;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class RegisterCorrectionLog {

  static final String REGISTER_CORRECTION_EVENT = "REGISTER_CORRECTION";

  private final RegisterCorrectionRepository correctionRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final Clock clock;

  void requireUnappliedTwoPersonApproval(CorrectionApproval approval, StatedOperator approver) {
    if (!approval.isApprovedBy(approver.email())) {
      throw new RegisterCorrectionRefusedException(
          NOT_APPROVED_BY_THE_STATED_OPERATOR,
          "The approval is not the stated operator's: proposalId="
              + approval.proposalId()
              + ", statement="
              + approver.jti());
    }
    if (approval.givenByOnePerson()) {
      throw new RegisterCorrectionRefusedException(
          PROPOSED_AND_APPROVED_BY_ONE_PERSON,
          "Proposed and approved by one person: proposalId=" + approval.proposalId());
    }
    if (correctionRepository.existsByDashboardProposalId(approval.proposalId())) {
      throw new RegisterCorrectionRefusedException(
          PROPOSAL_ALREADY_APPLIED,
          "Proposal already applied: proposalId=" + approval.proposalId());
    }
  }

  RegisterCorrection record(
      RegisterCorrection.RegisterCorrectionBuilder correction,
      String reason,
      CorrectionApproval approval,
      StatedOperator approver,
      Map<String, Object> change) {
    RegisterCorrection stored =
        correctionRepository.save(
            correction
                .reason(reason)
                .proposedBy(approval.proposedBy().email())
                .proposedByName(approval.proposedBy().name())
                .proposedAt(approval.proposedBy().at())
                .approvedBy(approver.email())
                .approvedByName(approver.name())
                .approvedAt(approval.approvedBy().at())
                .dashboardProposalId(approval.proposalId())
                .operatorStatementId(approver.jti())
                .createdAt(clock.instant())
                .build());
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("correctionId", stored.id());
    payload.put("kind", stored.correctionKind().name());
    payload.put("reason", stored.reason());
    payload.put("proposedBy", stored.proposedBy());
    payload.put("approvedBy", stored.approvedBy());
    payload.put("dashboardProposalId", stored.dashboardProposalId());
    payload.put("operatorStatementId", stored.operatorStatementId());
    payload.putAll(change);
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .orderId(stored.orderId())
            .eventType(REGISTER_CORRECTION_EVENT)
            .actor(stored.approvedBy())
            .dedupKey(REGISTER_CORRECTION_EVENT + ":" + stored.dashboardProposalId())
            .payload(payload)
            .build());
    return stored;
  }
}
