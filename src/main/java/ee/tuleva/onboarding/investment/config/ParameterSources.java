package ee.tuleva.onboarding.investment.config;

import static ee.tuleva.onboarding.investment.config.ParameterSourceType.UNKNOWN;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;

import ee.tuleva.onboarding.admin.StatedOperator;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
class ParameterSources {

  private static final int APPROVALS_TO_NAME_AN_UNKNOWN_SOURCE = 2;
  private static final int APPROVALS_TO_CHANGE_A_KNOWN_SOURCE = 3;

  private final ParameterSourceStore store;
  private final Clock clock;

  @Transactional
  ParameterSourceResponse set(ParameterSourceRequest request, StatedOperator operator) {
    var source = request.source();
    if (source.type() == UNKNOWN) {
      throw new ResponseStatusException(
          BAD_REQUEST, "A source is never set back to unknown: parameter=" + request.parameter());
    }
    var previous =
        store
            .lockedSourceTypeOf(request.parameter())
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        BAD_REQUEST, "Parameter has no source: parameter=" + request.parameter()));
    var evidence = request.evidence();
    Approvals.requireApprovedBy(
        evidence.proposal(), evidence.approvals(), operator, approvalsToReplace(previous));
    if (store.proposalApplied(evidence.proposalId())) {
      throw new ResponseStatusException(
          CONFLICT, "Source proposal already applied: proposalId=" + evidence.proposalId());
    }
    var at = clock.instant();
    long id = store.record(request, previous, operator, at);
    return new ParameterSourceResponse(
        id, request.parameter(), previous, source.type(), source.document(), source.point(), at);
  }

  private static int approvalsToReplace(ParameterSourceType previous) {
    return previous == UNKNOWN
        ? APPROVALS_TO_NAME_AN_UNKNOWN_SOURCE
        : APPROVALS_TO_CHANGE_A_KNOWN_SOURCE;
  }
}
