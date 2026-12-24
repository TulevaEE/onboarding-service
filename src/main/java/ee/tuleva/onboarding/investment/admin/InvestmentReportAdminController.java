package ee.tuleva.onboarding.investment.admin;

import ee.tuleva.onboarding.admin.AdminTokenValidator;
import ee.tuleva.onboarding.investment.report.publishing.InvestmentReportFile;
import ee.tuleva.onboarding.investment.report.publishing.InvestmentReportFiles;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.YearMonth;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/investment-reports")
@RequiredArgsConstructor
@Profile("!staging")
class InvestmentReportAdminController {

  private final AdminTokenValidator tokenValidator;
  private final InvestmentReportFiles reportFiles;

  @GetMapping("/{fund}/{month}")
  InvestmentReportFile report(
      @RequestHeader("X-Admin-Token") String token,
      @PathVariable TulevaFund fund,
      @PathVariable YearMonth month) {
    tokenValidator.validateWithOpsAccess(token);
    return reportFiles.fileFor(fund, month);
  }
}
