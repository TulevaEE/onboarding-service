package ee.tuleva.onboarding.investment.config;

import static ee.tuleva.onboarding.investment.config.ParameterChangeType.VERSION;
import static ee.tuleva.onboarding.investment.config.ParameterChangeType.WITHDRAWAL;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;

import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
class ParameterChanges {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final String INDEX_FUND = "FUND";
  private static final String FT = "FT";
  private static final Set<String> TRADABLE_TYPES = Set.of("ETF", INDEX_FUND);

  private final ParameterChangeStore store;
  private final ParameterSourceStore sources;
  private final InstrumentTradingExceptions tradingExceptions;
  private final InstrumentReferenceRepository instruments;
  private final Clock clock;

  @Transactional
  ParameterChangeResponse version(ParameterVersionRequest request, StatedOperator operator) {
    ParameterValueRules.requireSane(request.parameter(), request.value());
    var scope = request.scope();
    requireParameterValues(scope);
    var change = record(scope, request.effectiveDate(), VERSION, request.evidence(), operator);
    store.recordParameterValue(scope, request.effectiveDate(), request.value(), change.changeId());
    return change;
  }

  @Transactional
  ParameterChangeResponse withdraw(ParameterWithdrawalRequest request, StatedOperator operator) {
    var scope = request.scope();
    requireParameterValues(scope);
    var change = record(scope, request.effectiveDate(), WITHDRAWAL, request.evidence(), operator);
    store.recordParameterWithdrawal(scope, request.effectiveDate(), change.changeId());
    return change;
  }

  @Transactional
  ParameterChangeResponse unitReconciliationThreshold(
      UnitReconciliationThresholdVersionRequest request, StatedOperator operator) {
    ParameterValueRules.requireSane(request.warningUnits(), request.failUnits());
    var scope = request.scope();
    if (!store.hasUnitThresholds(request.fund().name())) {
      throw neverHadAValue(scope);
    }
    var change = record(scope, request.effectiveDate(), VERSION, request.evidence(), operator);
    store.recordUnitThreshold(
        request.fund().name(),
        request.effectiveDate(),
        request.warningUnits(),
        request.failUnits(),
        change.changeId());
    return change;
  }

  @Transactional
  ParameterChangeResponse instrumentTradingException(
      InstrumentTradingExceptionRequest request, StatedOperator operator) {
    requireNotBeforeTheLatestException(request.isin(), request.effectiveDate());
    var exception =
        request.keepingWhatItLeavesOutFrom(
            tradingExceptions.inForceOn(request.effectiveDate()).get(request.isin()));
    requireTradableAsNamed(exception);
    var change =
        record(request.scope(), request.effectiveDate(), VERSION, request.evidence(), operator);
    tradingExceptions.record(exception.recordedAs(change.changeId()));
    return change;
  }

  @Transactional
  ParameterChangeResponse instrumentTradingExceptionWithdrawal(
      InstrumentTradingExceptionWithdrawalRequest request, StatedOperator operator) {
    requireNotBeforeTheLatestException(request.isin(), request.effectiveDate());
    var inForce =
        Optional.ofNullable(
                tradingExceptions.inForceOn(request.effectiveDate()).get(request.isin()))
            .filter(request::withdrawsOnlySettingsOf)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        BAD_REQUEST,
                        ("The exception in force names no such setting to withdraw: isin=%s,"
                                + " effectiveDate=%s, settings=%s")
                            .formatted(
                                request.isin(), request.effectiveDate(), request.settings())));
    var change =
        record(request.scope(), request.effectiveDate(), WITHDRAWAL, request.evidence(), operator);
    tradingExceptions.record(request.leaving(inForce, change.changeId()));
    return change;
  }

  private void requireNotBeforeTheLatestException(String isin, LocalDate effectiveDate) {
    tradingExceptions
        .latestEffectiveDateOf(isin)
        .filter(effectiveDate::isBefore)
        .ifPresent(
            latest -> {
              throw new ResponseStatusException(
                  CONFLICT,
                  ("An exception for this instrument is already recorded from a later date, date"
                          + " this one on or after it: isin=%s, effectiveDate=%s, latest=%s")
                      .formatted(isin, effectiveDate, latest));
            });
  }

  private void requireTradableAsNamed(InstrumentTradingExceptionRequest exception) {
    String type =
        instruments
            .findByIsin(exception.isin())
            .map(InstrumentReference::getInstrumentType)
            .filter(TRADABLE_TYPES::contains)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        BAD_REQUEST,
                        "Instrument is not an ETF or FUND in instrument_reference: isin="
                            + exception.isin()));
    if (INDEX_FUND.equals(type) && FT.equals(exception.orderVenue())) {
      throw new ResponseStatusException(
          BAD_REQUEST, "Index funds go through SEB, not FT: isin=" + exception.isin());
    }
  }

  private void requireParameterValues(ParameterScope scope) {
    if (!store.hasValues(scope)) {
      throw neverHadAValue(scope);
    }
  }

  private ParameterChangeResponse record(
      ParameterScope scope,
      LocalDate effectiveDate,
      ParameterChangeType type,
      ParameterChangeEvidence evidence,
      StatedOperator operator) {
    requireForwardOnly(effectiveDate);
    evidence.requireApprovedBy(operator, sourceTypeOf(scope).approvalsRequired());
    if (store.proposalApplied(evidence.proposalId())) {
      throw new ResponseStatusException(
          CONFLICT, "Proposal already applied: proposalId=" + evidence.proposalId());
    }
    var at = clock.instant();
    long changeId = store.recordChange(scope, effectiveDate, type, evidence, operator, at);
    return new ParameterChangeResponse(
        changeId, scope.parameterName(), scope.fundCode(), scope.isin(), effectiveDate, type, at);
  }

  private ParameterSourceType sourceTypeOf(ParameterScope scope) {
    return sources
        .sourceTypeOf(scope.parameterName())
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Parameter has no stored source: parameter=" + scope.parameterName()));
  }

  private void requireForwardOnly(LocalDate effectiveDate) {
    var today = LocalDate.now(clock.withZone(TALLINN));
    if (effectiveDate.isBefore(today)) {
      throw new ResponseStatusException(
          BAD_REQUEST,
          "Parameter change dated before today: effectiveDate="
              + effectiveDate
              + ", today="
              + today);
    }
  }

  private static ResponseStatusException neverHadAValue(ParameterScope scope) {
    return new ResponseStatusException(
        BAD_REQUEST, "Parameter scope has never had a value: " + scope.describe());
  }
}
