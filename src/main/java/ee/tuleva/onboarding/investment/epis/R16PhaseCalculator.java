package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.R16Phase.ACTIVE;
import static ee.tuleva.onboarding.investment.epis.R16Phase.BUFFERED;
import static ee.tuleva.onboarding.investment.epis.R16Phase.IGNORE;
import static ee.tuleva.onboarding.investment.epis.R16Phase.VISIBLE;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class R16PhaseCalculator {

  private static final int R45_OVERLAP_WINDOW_START_DAY = 16;
  private static final int PAYMENT_WINDOW_END_DAY = 20;

  private final R45ReportService r45ReportService;

  public R16Phase phaseFor(@Nullable R16FundFlow flow, LocalDate today) {
    if (flow == null) {
      return IGNORE;
    }
    return phase(
        flow.fund(),
        flow.paymentDates(),
        today,
        () -> r45ReportService.getLatestRedRowSettlementDates(TUV100));
  }

  public R16Phase tradePrepPhaseFor(TulevaFund fund, R16PaymentDates dates, LocalDate asOfDate) {
    return phase(
        fund, dates, asOfDate, () -> r45ReportService.getRedRowSettlementDatesOn(TUV100, asOfDate));
  }

  public boolean isCoveredByTheTradeDaysR45(
      TulevaFund fund, R16PaymentDates dates, LocalDate asOfDate) {
    return isSuppressedByR45(
        fund,
        dates.paymentMonth(),
        () -> r45ReportService.getRedRowSettlementDatesOn(TUV100, asOfDate));
  }

  public boolean knowsTradePrepPhaseOf(TulevaFund fund, LocalDate asOfDate) {
    return fund != TUV100 || r45ReportService.hasReportOn(asOfDate);
  }

  public boolean isSuppressedByR45(R16FundFlow flow) {
    return isSuppressedByR45(
        flow.fund(),
        flow.paymentMonth(),
        () -> r45ReportService.getLatestRedRowSettlementDates(TUV100));
  }

  public boolean isPaymentWindowOver(YearMonth paymentMonth, LocalDate today) {
    return today.isAfter(paymentMonth.atDay(PAYMENT_WINDOW_END_DAY));
  }

  private R16Phase phase(
      TulevaFund fund,
      R16PaymentDates dates,
      LocalDate today,
      Supplier<List<LocalDate>> r45RedRowSettlementDates) {
    if (isPaymentWindowOver(YearMonth.from(dates.paymentMonth()), today)) {
      return IGNORE;
    }
    if (isSuppressedByR45(fund, dates.paymentMonth(), r45RedRowSettlementDates)) {
      return IGNORE;
    }
    if (today.isBefore(dates.sellByDate())) {
      return VISIBLE;
    }
    if (today.isBefore(dates.paymentDeadline())) {
      return ACTIVE;
    }
    return BUFFERED;
  }

  private static boolean isSuppressedByR45(
      TulevaFund fund, LocalDate paymentMonth, Supplier<List<LocalDate>> r45RedRowSettlementDates) {
    if (fund != TUV100) {
      return false;
    }
    LocalDate windowStart = paymentMonth.withDayOfMonth(R45_OVERLAP_WINDOW_START_DAY);
    LocalDate windowEnd = paymentMonth.withDayOfMonth(PAYMENT_WINDOW_END_DAY);
    return r45RedRowSettlementDates.get().stream()
        .anyMatch(date -> !date.isBefore(windowStart) && !date.isAfter(windowEnd));
  }
}
