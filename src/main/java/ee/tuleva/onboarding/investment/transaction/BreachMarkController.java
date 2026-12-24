package ee.tuleva.onboarding.investment.transaction;

import static org.springframework.http.HttpStatus.FORBIDDEN;

import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.investment.transaction.Actor.TokenOperator;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
@Profile("!staging")
@NullMarked
public class BreachMarkController {

  private final BreachMarks breachMarks;
  private final AdminTokenAuthenticator authenticator;

  @PostMapping("/transaction-batches/{id}/technical-breaches")
  public BreachMark markTechnicalBreach(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @RequestHeader(name = "X-Admin-Token", required = false) @Nullable String token,
      @PathVariable Long id,
      @Valid @RequestBody MarkTechnicalBreachRequest request) {

    var actor = authenticator.resolveOperator(statedOperator, token);
    requireANamedPerson(actor);

    log.info(
        "Admin marked a breach as technical: batchId={}, kind={}, isin={}, actor={}",
        id,
        request.kind(),
        request.isin(),
        actor.loggedAs());

    return breachMarks.markTechnical(id, request, actor.recordedAs());
  }

  @PostMapping("/transaction-batches/{id}/real-breaches")
  public BreachMark markRealBreach(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @RequestHeader(name = "X-Admin-Token", required = false) @Nullable String token,
      @PathVariable Long id,
      @Valid @RequestBody MarkRealBreachRequest request) {

    var actor = authenticator.resolveOperator(statedOperator, token);
    requireANamedPerson(actor);

    log.info(
        "Admin marked a breach as real with a Rebalance to follow: batchId={}, isin={},"
            + " rebalanceOn={}, actor={}",
        id,
        request.isin(),
        request.rebalanceOn(),
        actor.loggedAs());

    return breachMarks.markReal(id, request, actor.recordedAs());
  }

  private void requireANamedPerson(Actor actor) {
    if (actor instanceof TokenOperator operator
        && !authenticator.isNamedOperator(operator.name())) {
      throw new ResponseStatusException(
          FORBIDDEN, "Only a named operator can mark a breach: actor=" + operator.name());
    }
  }
}
