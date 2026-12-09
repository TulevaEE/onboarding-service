package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.R16Reserve.Basis.COVERED_BY_R45;
import static ee.tuleva.onboarding.investment.transaction.R16Reserve.Basis.FORECAST_NOT_YET_BOOKED;
import static ee.tuleva.onboarding.investment.transaction.R16TypeForecast.Status.BOOKED;
import static ee.tuleva.onboarding.investment.transaction.R16TypeForecast.Status.NOTHING_FORECAST;
import static ee.tuleva.onboarding.investment.transaction.R16TypeForecast.Status.NOT_BOOKED;
import static ee.tuleva.onboarding.ledger.RegistrarPayoutReason.FUND_PENSION;
import static ee.tuleva.onboarding.ledger.RegistrarPayoutReason.ONE_OFF_WITHDRAWAL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static java.util.stream.Collectors.toUnmodifiableSet;

import ee.tuleva.onboarding.investment.epis.R16FlowCalculationService;
import ee.tuleva.onboarding.investment.epis.R16FundFlow;
import ee.tuleva.onboarding.investment.epis.R16PaymentDates;
import ee.tuleva.onboarding.investment.epis.R16Phase;
import ee.tuleva.onboarding.investment.epis.R16PhaseCalculator;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR16;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingReport;
import ee.tuleva.onboarding.investment.transaction.R16TypeForecast.Status;
import ee.tuleva.onboarding.ledger.RegistrarCashFlowRepository;
import ee.tuleva.onboarding.ledger.RegistrarPayoutBooking;
import ee.tuleva.onboarding.ledger.RegistrarPayoutReason;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class R16OutflowReader {

  private static final Set<TulevaFund> R16_FUNDS = Set.of(TUK75, TUK00, TUV100);

  private final R16FlowCalculationService r16FlowCalculationService;
  private final R16PhaseCalculator r16PhaseCalculator;
  private final RegistrarCashFlowRepository registrarCashFlows;

  R16Reserve read(TulevaFund fund, LocalDate asOfDate, CashHorizon horizon, R16Reserves reserves) {
    if (!R16_FUNDS.contains(fund)) {
      return R16Reserve.NONE;
    }
    return r16FlowCalculationService
        .calculateThisMonthsFlows(fund, asOfDate)
        .map(flow -> reserve(flow, asOfDate, horizon, reserves))
        .orElse(R16Reserve.NONE);
  }

  Optional<Long> uploadRead(TulevaFund fund, LocalDate asOfDate) {
    if (!R16_FUNDS.contains(fund)) {
      return Optional.empty();
    }
    return r16FlowCalculationService.thisMonthsUploadId(asOfDate);
  }

  Optional<MissingReport> missingR16(TulevaFund fund, LocalDate asOfDate) {
    if (!R16_FUNDS.contains(fund) || !r16PhaseCalculator.knowsTradePrepPhaseOf(fund, asOfDate)) {
      return Optional.empty();
    }
    YearMonth paymentMonth = YearMonth.from(asOfDate);
    R16PaymentDates dates = r16FlowCalculationService.paymentDates(paymentMonth);
    if (!countsOutflow(r16PhaseCalculator.tradePrepPhaseFor(fund, dates, asOfDate))
        || r16FlowCalculationService.isLoaded(paymentMonth)) {
      return Optional.empty();
    }
    return Optional.of(new MissingR16(paymentMonth, dates.paymentDeadline(), dates.sellByDate()));
  }

  private R16Reserve reserve(
      R16FundFlow flow, LocalDate asOfDate, CashHorizon horizon, R16Reserves reserves) {
    if (r16PhaseCalculator.isCoveredByTheTradeDaysR45(flow.fund(), flow.paymentDates(), asOfDate)) {
      return new R16Reserve(COVERED_BY_R45, List.of(), reserves.soft(), reserves.hard(), ZERO);
    }
    Set<RegistrarPayoutReason> booked = typesBooked(flow, horizon);
    List<R16TypeForecast> types =
        List.of(
            forecast(FUND_PENSION, flow.fondimaksedUnits(), flow.fondimaksedEur(), booked),
            forecast(ONE_OFF_WITHDRAWAL, flow.uhekordsedUnits(), flow.uhekordsedEur(), booked));
    BigDecimal stillToPay =
        types.stream()
            .filter(R16TypeForecast::stillToPay)
            .map(R16TypeForecast::eur)
            .reduce(ZERO, BigDecimal::add);
    return new R16Reserve(
        FORECAST_NOT_YET_BOOKED,
        types,
        reserves.soft(),
        reserves.hard(),
        belowTheHardReserve(stillToPay, reserves));
  }

  private static BigDecimal belowTheHardReserve(BigDecimal stillToPay, R16Reserves reserves) {
    BigDecimal hard = reserves.hard();
    if (hard == null) {
      return stillToPay;
    }
    return ZERO.max(stillToPay.subtract(reserves.soft().subtract(hard)));
  }

  private Set<RegistrarPayoutReason> typesBooked(R16FundFlow flow, CashHorizon horizon) {
    LocalDate monthEnd = YearMonth.from(flow.paymentMonth()).atEndOfMonth();
    LocalDate lastBookingDay = horizon.lastBookingDay();
    LocalDate through = lastBookingDay.isBefore(monthEnd) ? lastBookingDay : monthEnd;
    if (through.isBefore(flow.sellByDate())) {
      return Set.of();
    }
    return registrarCashFlows.findPayoutBookings(flow.fund(), flow.sellByDate(), through).stream()
        .filter(payout -> horizon.holds(payout.externalReference(), payout.bookingDate()))
        .map(RegistrarPayoutBooking::reason)
        .collect(toUnmodifiableSet());
  }

  private static R16TypeForecast forecast(
      RegistrarPayoutReason type,
      BigDecimal units,
      BigDecimal eur,
      Set<RegistrarPayoutReason> booked) {
    Status status =
        units.signum() <= 0 ? NOTHING_FORECAST : booked.contains(type) ? BOOKED : NOT_BOOKED;
    return new R16TypeForecast(type, units, eur, status);
  }

  private static boolean countsOutflow(R16Phase phase) {
    return switch (phase) {
      case ACTIVE, BUFFERED -> true;
      case IGNORE, VISIBLE -> false;
    };
  }
}
