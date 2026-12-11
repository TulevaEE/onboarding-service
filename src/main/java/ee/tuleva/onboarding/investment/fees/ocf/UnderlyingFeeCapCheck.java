package ee.tuleva.onboarding.investment.fees.ocf;

import static ee.tuleva.onboarding.investment.config.InvestmentParameter.UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.UNDERLYING_FUND_ONGOING_CHARGES_CAP;
import static ee.tuleva.onboarding.investment.fees.ocf.OcfGap.MONTH_END_NAV_NOT_PUBLISHED;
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
import ee.tuleva.onboarding.tulevafund.TulevaFund;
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

  private static final String LINE_INDENT = "  ";
  private static final String WEIGHTED_AVERAGE = "weighted average of the underlying funds";
  private static final String SISEKORD_4_P_2_4_3_9_ACTION =
      "Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).";

  private final InvestmentParameterRepository parameters;
  private final OperationsNotificationService notificationService;

  void check(YearMonth month, List<OcfRunOutcome> outcomes) {
    try {
      var findings =
          outcomes.stream()
              .filter(Computed.class::isInstance)
              .map(Computed.class::cast)
              .flatMap(this::findingsOf)
              .toList();
      if (!findings.isEmpty()) {
        notificationService.sendMessage(message(month, findings), INVESTMENT, ERROR);
      }
    } catch (Exception e) {
      log.error("Underlying fund fee cap check failed: month={}", month, e);
    }
  }

  private Stream<String> findingsOf(Computed computed) {
    try {
      var heldCap = capOf(UNDERLYING_FUND_ONGOING_CHARGES_CAP, computed);
      var weightedCap = capOf(UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP, computed);
      if (held(computed).findAny().isEmpty()) {
        return Stream.of(notChecked(computed.fund(), "no holdings were weighed for the month"));
      }
      return Stream.of(
          heldCap
              .map(cap -> heldAboveTheCap(computed, cap))
              .orElseGet(
                  () ->
                      Stream.of(
                          notChecked(
                              computed.fund(), "no cap for its underlying funds is stored"))),
          weightedAboveTheCap(computed, weightedCap),
          checkedOnlyAgainstAnEarlierNav(computed))
          .flatMap(lines -> lines)
          .toList()
          .stream();
    } catch (RuntimeException e) {
      log.error(
          "Underlying fund fee cap check failed: fund={}, month={}",
          computed.fund().getCode(),
          computed.month(),
          e);
      return Stream.of(notChecked(computed.fund(), "the check failed; see the logs"));
    }
  }

  private Optional<BigDecimal> capOf(InvestmentParameter cap, Computed computed) {
    return parameters.findLatestValueIfPresent(
        cap, computed.fund(), computed.month().atEndOfMonth());
  }

  private static Stream<String> heldAboveTheCap(Computed computed, BigDecimal cap) {
    return held(computed)
        .filter(holding -> holding.higherOfPublishedAndNetOcf().compareTo(cap) > 0)
        .map(holding -> holding.rate().isin())
        .distinct()
        .sorted()
        .map(isin -> aboveTheCap(computed.fund(), isin, cap));
  }

  private static Stream<String> weightedAboveTheCap(
      Computed computed, Optional<BigDecimal> weightedCap) {
    return weightedCap.stream()
        .filter(cap -> weightedHigherOfPublishedAndNetOcf(computed).compareTo(cap) > 0)
        .map(cap -> aboveTheCap(computed.fund(), WEIGHTED_AVERAGE, cap));
  }

  private static BigDecimal weightedHigherOfPublishedAndNetOcf(Computed computed) {
    var totalWeight = held(computed).map(OcfHolding::weight).reduce(ZERO, BigDecimal::add);
    return held(computed)
        .map(holding -> holding.weight().multiply(holding.higherOfPublishedAndNetOcf()))
        .reduce(ZERO, BigDecimal::add)
        .divide(totalWeight, WEIGHT_SCALE, HALF_UP);
  }

  private static Stream<OcfHolding> held(Computed computed) {
    return computed.holdings().stream().filter(holding -> holding.weight().signum() > 0);
  }

  private static String aboveTheCap(TulevaFund fund, String holding, BigDecimal cap) {
    return "%s %s: ongoing charges above the %s%% prospectus cap"
        .formatted(
            fund.getCode(), holding, cap.movePointRight(2).stripTrailingZeros().toPlainString());
  }

  private static Stream<String> checkedOnlyAgainstAnEarlierNav(Computed computed) {
    if (!computed.gaps().contains(MONTH_END_NAV_NOT_PUBLISHED)) {
      return Stream.empty();
    }
    return Stream.of(
        "%s: prospectus caps checked only against an earlier NAV's holdings; the month-end NAV is"
                .formatted(computed.fund().getCode())
            + " not published");
  }

  private static String notChecked(TulevaFund fund, String reason) {
    return "%s: prospectus caps not checked, %s".formatted(fund.getCode(), reason);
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
