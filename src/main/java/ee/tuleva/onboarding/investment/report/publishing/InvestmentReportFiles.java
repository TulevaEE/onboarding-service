package ee.tuleva.onboarding.investment.report.publishing;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.report.publishing.data.InvestmentReportDataService;
import ee.tuleva.onboarding.investment.report.publishing.pdf.InvestmentReportContext;
import ee.tuleva.onboarding.investment.report.publishing.pdf.InvestmentReportPdfGenerator;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class InvestmentReportFiles {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final BigDecimal LOWEST_SHARE_OF_NAV_THE_ASSETS_MAY_ADD_UP_TO =
      new BigDecimal("0.985");
  private static final BigDecimal HIGHEST_SHARE_OF_NAV_THE_ASSETS_MAY_ADD_UP_TO =
      new BigDecimal("1.015");

  private final InvestmentReportDataService dataService;
  private final InvestmentReportPdfGenerator pdfGenerator;
  private final PublicHolidays publicHolidays;
  private final Clock clock;

  public InvestmentReportFile fileFor(TulevaFund fund, YearMonth month) {
    refuseAMonthThatHasNotEnded(month);
    var navDate = monthEndNavDate(fund, month);
    logQuantityWarnings(fund, month);
    var report = dataService.getReportData(fund, month);
    refuseAssetsThatDoNotAddUpToTheNav(fund, navDate, report);
    var filename = FundReportMapping.forFund(fund).uploadedPdfFilename(month);
    return InvestmentReportFile.of(fund, month, filename, pdfGenerator.generatePdf(report));
  }

  private void refuseAMonthThatHasNotEnded(YearMonth month) {
    if (!month.isBefore(YearMonth.now(clock.withZone(TALLINN)))) {
      throw new InvestmentReportRefusedException(
          "%s has not ended yet, so its report cannot be made".formatted(month));
    }
  }

  private LocalDate monthEndNavDate(TulevaFund fund, YearMonth month) {
    var navDate =
        dataService
            .findNavDate(fund, month)
            .orElseThrow(
                () ->
                    new InvestmentReportRefusedException(
                        "%s has no published NAV in %s, so its report for that month cannot be made"
                            .formatted(fund.getCode(), month)));
    var monthEndNavDate = publicHolidays.lastWorkingDayOf(month);
    if (!navDate.equals(monthEndNavDate)) {
      throw new InvestmentReportRefusedException(
          ("%s's latest published NAV in %s is of %s, not of the month's last working day %s,"
                  + " so its report would not show the month's end")
              .formatted(fund.getCode(), month, navDate, monthEndNavDate));
    }
    return navDate;
  }

  private void logQuantityWarnings(TulevaFund fund, YearMonth month) {
    var warnings = dataService.validateQuantities(fund, month);
    if (!warnings.isEmpty()) {
      log.warn(
          "Investment report quantities differ from the cost basis: fund={}, month={}, warnings={}",
          fund.getCode(),
          month,
          warnings);
    }
  }

  private static void refuseAssetsThatDoNotAddUpToTheNav(
      TulevaFund fund, LocalDate navDate, InvestmentReportContext report) {
    var share = report.totalAssetsNavPercent();
    if (share.compareTo(LOWEST_SHARE_OF_NAV_THE_ASSETS_MAY_ADD_UP_TO) < 0
        || share.compareTo(HIGHEST_SHARE_OF_NAV_THE_ASSETS_MAY_ADD_UP_TO) > 0) {
      throw new InvestmentReportRefusedException(
          ("%s's assets add up to %.2f%% of its NAV on %s, outside 98.5–101.5%%, so its report"
                  + " was not made")
              .formatted(fund.getCode(), share.movePointRight(2), navDate));
    }
  }
}
