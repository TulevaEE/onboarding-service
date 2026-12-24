package ee.tuleva.onboarding.savings.fund.admin;

import static org.springframework.format.annotation.DateTimeFormat.ISO.DATE;

import ee.tuleva.onboarding.admin.AdminTokenValidator;
import ee.tuleva.onboarding.savings.fund.nav.NavReleaseApproval;
import ee.tuleva.onboarding.savings.fund.nav.NavReleaseService;
import ee.tuleva.onboarding.savings.fund.nav.NavReleaseStatus;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/admin/nav")
@RequiredArgsConstructor
@Profile("!staging")
public class NavReleaseAdminController {

  private final AdminTokenValidator tokenValidator;
  private final NavReleaseService navReleaseService;

  @GetMapping("/{fund}/{navDate}")
  public NavReleaseStatus status(
      @RequestHeader("X-Admin-Token") String token,
      @PathVariable TulevaFund fund,
      @PathVariable @DateTimeFormat(iso = DATE) LocalDate navDate) {
    tokenValidator.validateWithOpsAccess(token);
    return navReleaseService.status(fund, navDate);
  }

  @PostMapping("/{fund}/{navDate}/release")
  public NavReleaseStatus release(
      @RequestHeader("X-Admin-Token") String token,
      @PathVariable TulevaFund fund,
      @PathVariable @DateTimeFormat(iso = DATE) LocalDate navDate,
      @RequestBody NavReleaseApproval approval) {
    tokenValidator.validateWithOpsAccess(token);
    log.info(
        "Admin releasing NAV: fund={}, navDate={}, navPerUnit={}, aum={}, approvers={}",
        fund,
        navDate,
        approval.navPerUnit(),
        approval.aum(),
        approval.numberOfApprovers());
    return navReleaseService.release(fund, navDate, approval);
  }
}
