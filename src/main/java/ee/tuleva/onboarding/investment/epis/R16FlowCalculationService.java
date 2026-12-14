package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.SummaryData.number;
import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;

import ee.tuleva.onboarding.investment.calendar.EstonianCalendar;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class R16FlowCalculationService {

  private static final int PAYMENT_DEADLINE_DAY_OF_MONTH = 15;
  private static final int SELL_BY_BUSINESS_DAYS_BEFORE_DEADLINE = 5;

  private final EpisReportUploadRepository uploadRepository;
  private final EpisReportSummaryRepository summaryRepository;
  private final OwnFundNavProvider ownFundNavProvider;
  private final EstonianCalendar estonianCalendar;

  public Optional<R16FundFlow> calculateThisMonthsFlows(TulevaFund fund, LocalDate asOfDate) {
    return calculateMonthsFlows(fund, YearMonth.from(asOfDate), asOfDate);
  }

  public Optional<R16FundFlow> calculateMonthsFlows(
      TulevaFund fund, YearMonth paymentMonth, LocalDate asOfDate) {
    return monthsUpload(paymentMonth).flatMap(upload -> flowOf(upload, fund, asOfDate));
  }

  public Optional<Long> thisMonthsUploadId(LocalDate asOfDate) {
    return monthsUpload(YearMonth.from(asOfDate)).map(EpisReportUpload::getId);
  }

  private Optional<EpisReportUpload> monthsUpload(YearMonth paymentMonth) {
    return uploadRepository.findTopByReportTypeAndPaymentMonthStartOrderByIdDesc(
        R16_FORECASTED_PAYMENTS, paymentMonth.atDay(1));
  }

  private Optional<R16FundFlow> flowOf(
      EpisReportUpload upload, TulevaFund fund, LocalDate asOfDate) {
    return summaryRepository
        .findByUploadIdAndFund(upload.getId(), fund)
        .map(summary -> toFlow(fund, summary, asOfDate));
  }

  private R16FundFlow toFlow(TulevaFund fund, EpisReportSummary summary, LocalDate asOfDate) {
    BigDecimal fondimaksedUnits = number(summary.getData(), "fondimaksedUnits");
    BigDecimal uhekordsedUnits = number(summary.getData(), "uhekordsedUnits");
    YearMonth paymentMonth = YearMonth.parse(String.valueOf(summary.getData().get("paymentMonth")));

    BigDecimal nav = ownFundNavProvider.latestNav(fund, asOfDate);
    BigDecimal totalOutflowEur = fondimaksedUnits.add(uhekordsedUnits).multiply(nav);
    R16PaymentDates dates = paymentDates(paymentMonth);

    return new R16FundFlow(
        fund,
        fondimaksedUnits,
        uhekordsedUnits,
        totalOutflowEur,
        dates.paymentMonth(),
        dates.paymentDeadline(),
        dates.sellByDate(),
        fondimaksedUnits.multiply(nav),
        uhekordsedUnits.multiply(nav));
  }

  public Optional<YearMonth> newestLoadedPaymentMonth() {
    return uploadRepository
        .findTopByReportTypeAndPaymentMonthStartIsNotNullOrderByPaymentMonthStartDescIdDesc(
            R16_FORECASTED_PAYMENTS)
        .map(EpisReportUpload::requiredPaymentMonth);
  }

  public boolean isLoaded(YearMonth paymentMonth) {
    return uploadRepository.existsByReportTypeAndPaymentMonthStart(
        R16_FORECASTED_PAYMENTS, paymentMonth.atDay(1));
  }

  public R16PaymentDates paymentDates(YearMonth paymentMonth) {
    LocalDate paymentDeadline =
        estonianCalendar.nextOrSameBusinessDay(paymentMonth.atDay(PAYMENT_DEADLINE_DAY_OF_MONTH));
    LocalDate sellByDate =
        estonianCalendar.subtractBusinessDays(
            paymentDeadline, SELL_BY_BUSINESS_DAYS_BEFORE_DEADLINE);
    return new R16PaymentDates(paymentMonth.atDay(1), paymentDeadline, sellByDate);
  }
}
