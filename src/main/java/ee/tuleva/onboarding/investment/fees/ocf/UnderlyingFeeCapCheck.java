package ee.tuleva.onboarding.investment.fees.ocf;

import static ee.tuleva.onboarding.investment.config.InvestmentParameter.UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.UNDERLYING_FUND_ONGOING_CHARGES_CAP;
import static ee.tuleva.onboarding.investment.fees.ocf.OcfHolding.WEIGHT_SCALE;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.ERROR;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.stream.Collectors.joining;

import ee.tuleva.onboarding.investment.config.InvestmentParameter;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.fees.ocf.OcfRunOutcome.Computed;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class UnderlyingFeeCapCheck {

  private static final int CAP_DECIMAL_PLACES = 2;
  private static final String LINE_INDENT = "  ";
  private static final String WEIGHTED_AVERAGE = "weighted average of the underlying funds";
  private static final String SISEKORD_4_P_2_4_3_9_ACTION =
      "Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).";

  private final InvestmentParameterRepository parameters;
  private final OperationsNotificationService notificationService;

  void check(YearMonth month, List<OcfRunOutcome> outcomes) {
    var findings =
        outcomes.stream()
            .filter(Computed.class::isInstance)
            .map(Computed.class::cast)
            .flatMap(this::findingsOf)
            .toList();
    if (findings.isEmpty()) {
      return;
    }
    try {
      notificationService.sendMessage(message(month, findings), INVESTMENT, ERROR);
    } catch (Exception e) {
      log.error("Failed to send the underlying fund fee cap alert: month={}", month, e);
    }
  }

  private Stream<String> findingsOf(Computed computed) {
    try {
      return Stream.concat(heldAboveTheCap(computed), weightedAboveTheCap(computed))
          .toList()
          .stream();
    } catch (RuntimeException e) {
      log.error(
          "Underlying fund fee caps could not be read: fund={}, month={}",
          computed.fund().getCode(),
          computed.month(),
          e);
      return Stream.of(
          "%s: the prospectus caps could not be read, so the fund was not checked; see the logs"
              .formatted(computed.fund().getCode()));
    }
  }

  private Stream<String> heldAboveTheCap(Computed computed) {
    return capOf(UNDERLYING_FUND_ONGOING_CHARGES_CAP, computed).stream()
        .flatMap(
            cap ->
                held(computed)
                    .filter(holding -> holding.rate().netOcf().compareTo(cap) > 0)
                    .map(holding -> holding.rate().isin())
                    .distinct()
                    .sorted()
                    .map(isin -> aboveTheCap(computed, isin, cap)));
  }

  private Stream<String> weightedAboveTheCap(Computed computed) {
    return capOf(UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP, computed).stream()
        .filter(
            cap ->
                weightedNetOcf(computed).filter(average -> average.compareTo(cap) > 0).isPresent())
        .map(cap -> aboveTheCap(computed, WEIGHTED_AVERAGE, cap));
  }

  private Optional<BigDecimal> capOf(InvestmentParameter cap, Computed computed) {
    return parameters.findLatestValueIfPresent(
        cap, computed.fund(), computed.month().atEndOfMonth());
  }

  private static Optional<BigDecimal> weightedNetOcf(Computed computed) {
    var totalWeight = held(computed).map(OcfHolding::weight).reduce(ZERO, BigDecimal::add);
    if (totalWeight.signum() == 0) {
      return Optional.empty();
    }
    return Optional.of(
        held(computed)
            .map(holding -> holding.weight().multiply(holding.rate().netOcf()))
            .reduce(ZERO, BigDecimal::add)
            .divide(totalWeight, WEIGHT_SCALE, HALF_UP));
  }

  private static Stream<OcfHolding> held(Computed computed) {
    return computed.holdings().stream().filter(holding -> holding.weight().signum() > 0);
  }

  private static String aboveTheCap(Computed computed, String holding, BigDecimal cap) {
    return "%s %s: net ongoing charges above the %s%% prospectus cap"
        .formatted(
            computed.fund().getCode(), holding, ComputedFundLine.percent(cap, CAP_DECIMAL_PLACES));
  }

  private static String message(YearMonth month, List<String> findings) {
    return Stream.of(
            Stream.of("❌ UNDERLYING FUND FEE CAPS: month=%s".formatted(month)),
            findings.stream().map(finding -> LINE_INDENT + finding),
            Stream.of(LINE_INDENT + SISEKORD_4_P_2_4_3_9_ACTION))
        .flatMap(lines -> lines)
        .collect(joining("\n"));
  }
}
