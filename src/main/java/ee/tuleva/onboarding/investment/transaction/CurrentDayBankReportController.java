package ee.tuleva.onboarding.investment.transaction;

import static org.springframework.http.HttpStatus.ACCEPTED;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
@Profile("!staging")
@NullMarked
public class CurrentDayBankReportController {

  private final AdminTokenAuthenticator authenticator;
  private final CurrentDayBankReportRefresh currentDayBankReportRefresh;

  @PostMapping("/funds/{fund}/current-day-bank-report-refresh")
  @ResponseStatus(ACCEPTED)
  public void refreshCurrentDayBankReports(
      @RequestHeader("X-Admin-Token") String token, @PathVariable TulevaFund fund) {
    var actor = authenticator.resolveActor(token);
    log.info("Admin requested SEB current-day reports: fund={}, actor={}", fund, actor);
    currentDayBankReportRefresh.requestFor(fund);
  }
}
