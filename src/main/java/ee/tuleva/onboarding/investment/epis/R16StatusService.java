package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class R16StatusService {

  private static final List<TulevaFund> R16_FUNDS =
      List.of(TulevaFund.TUK75, TulevaFund.TUK00, TulevaFund.TUV100);

  private final R16FlowCalculationService flowCalculationService;
  private final R16PhaseCalculator phaseCalculator;
  private final Clock clock;

  public List<R16FundStatus> status() {
    LocalDate today = today();
    YearMonth paymentMonth = paymentMonthShownOn(today);
    return R16_FUNDS.stream().map(fund -> fundStatus(fund, paymentMonth, today)).toList();
  }

  public Optional<MissingThisMonthsR16> missingThisMonthsR16() {
    LocalDate today = today();
    YearMonth thisMonth = YearMonth.from(today);
    if (phaseCalculator.isPaymentWindowOver(thisMonth, today)
        || flowCalculationService.isLoaded(thisMonth)) {
      return Optional.empty();
    }
    return Optional.of(
        flowCalculationService
            .newestLoadedPaymentMonth()
            .map(newest -> new MissingThisMonthsR16(thisMonth, newest))
            .orElseGet(() -> new MissingThisMonthsR16(thisMonth)));
  }

  private YearMonth paymentMonthShownOn(LocalDate today) {
    YearMonth thisMonth = YearMonth.from(today);
    return phaseCalculator.isPaymentWindowOver(thisMonth, today)
        ? thisMonth.plusMonths(1)
        : thisMonth;
  }

  private LocalDate today() {
    return LocalDate.now(clock.withZone(ZoneId.of(TIMEZONE)));
  }

  private R16FundStatus fundStatus(TulevaFund fund, YearMonth paymentMonth, LocalDate today) {
    Optional<R16FundFlow> flow =
        flowCalculationService.calculateMonthsFlows(fund, paymentMonth, today);
    R16Phase phase = phaseCalculator.phaseFor(flow.orElse(null), today);
    return flow.map(fundFlow -> toStatus(fundFlow, phase))
        .orElseGet(() -> new R16FundStatus(fund, phase, null, null, null, null, null, null, false));
  }

  private R16FundStatus toStatus(R16FundFlow flow, R16Phase phase) {
    return new R16FundStatus(
        flow.fund(),
        phase,
        flow.fondimaksedUnits(),
        flow.uhekordsedUnits(),
        flow.totalOutflowEur(),
        flow.paymentMonth(),
        flow.paymentDeadline(),
        flow.sellByDate(),
        phaseCalculator.isSuppressedByR45(flow));
  }
}
