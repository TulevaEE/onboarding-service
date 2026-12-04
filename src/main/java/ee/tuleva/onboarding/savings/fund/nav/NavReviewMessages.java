package ee.tuleva.onboarding.savings.fund.nav;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toMap;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

final class NavReviewMessages {

  private static final String WHY_NOT_SENT_TODAY =
      """
      Either it is held for review (see the 🔴 HELD message in #nav-teated, and the funds@tuleva.ee review email if one was sent), or the email to SEB failed or is still being sent. Check #nav-teated for which.
      A release sends it either way (two approvers). Until 17:45 a recalculation that passes the check also sends it.""";

  private NavReviewMessages() {}

  static String held(
      NavCalculationResult result,
      String reason,
      ReviewEmail reviewEmail,
      Optional<String> whatItMeansForThePublicNav) {
    return """
        🔴 NAV report HELD for review — NOT sent to SEB.
        %s
        %s%s
        Until 17:45 today, unless it is released or passes the check first, the NAV is recalculated every 5–15 minutes and this message repeats. After 17:45 nothing repeats it.

        What to do now:
        1. Verify the NAV in the "%s NAV arvutamine ..." email (funds@tuleva.ee) reconciles with the SEB custodian report.
        2. If correct, release it. The release sends the report to SEB; do not forward the email by hand.
        %s
        3. Optional (needs compliance sign-off) — widen the TD gate going forward:
           INSERT INTO investment_parameter (parameter_name, fund_code, effective_date, numeric_value) VALUES ('TRACKING_BREACH_THRESHOLD', NULL, CURRENT_DATE, 0.005);"""
        .formatted(
            reason,
            reviewEmail.csvLine(),
            whatItMeansForThePublicNav.map(line -> "\n" + line).orElse(""),
            result.fund().getCode(),
            howToRelease(result));
  }

  static String publicNavChanged(
      NavCalculationResult result, String reason, ReviewEmail reviewEmail) {
    return """
        🔴 %s NAV recalculated to a value other than the public one — held for review, NOT sent to SEB.
        %s
        %s
        Issuing and redemptions price at the public NAV in index_values, which is append-only.
        Until 17:45 today, unless it is corrected or released first, the NAV is recalculated every 5–15 minutes and this message repeats. After 17:45 nothing repeats it.

        What to do now:
        1. Check the recalculated NAV against the SEB custodian report.
        2. If it is correct, correct the NAV and AUM of navDate=%s in index_values by hand. The next recalculation then goes to SEB on its own.
        3. Or release it once index_values holds its values; the release refuses while they differ.
        %s"""
        .formatted(
            result.fund().getCode(),
            reason,
            reviewEmail.csvLine(),
            result.positionReportDate(),
            howToRelease(result));
  }

  static String revised(NavCalculationResult result, String reason, ReviewEmail reviewEmail) {
    String fundCode = result.fund().getCode();
    String savingsFundStep =
        result.fund().isSavingsFund()
            ? "\n4. %s only: the public NAV in index_values is append-only and still holds the earlier value; correct it manually."
                .formatted(fundCode)
            : "";
    return """
        🔴 NAV REVISED after the custodian position report changed — held for review, NOT sent to SEB.
        fund=%s, navDate=%s: %s
        %s

        What to do now:
        1. Check the changed rows against the new SEB position report.
        2. If correct, release it. The release sends the revised report to SEB; do not forward the email by hand.
        %s
        3. Until it is released, onboarding-service reads only a NAV SEB has received.%s"""
        .formatted(
            fundCode,
            result.positionReportDate(),
            reason,
            reviewEmail.csvLine(),
            howToRelease(result),
            savingsFundStep);
  }

  static String notSentToSeb(List<UnsentNav> navs, String checkedAt) {
    return """
        🔴 NAV calculated but NOT sent to SEB: funds=%s, checkedAt=%s Tallinn.
        %s
        %s"""
        .formatted(fundCodesOf(navs), checkedAt, WHY_NOT_SENT_TODAY, howToRelease(navs));
  }

  static String notSentToSebPastTheDeadline(List<UnsentNav> navs, LocalTime deadline) {
    return """
        URGENT: NAV calculated but NOT sent to SEB, deadline was %s Tallinn: funds=%s.
        %s
        %s"""
        .formatted(deadline, fundCodesOf(navs), WHY_NOT_SENT_TODAY, howToRelease(navs));
  }

  static String notSentToSebFromAnEarlierDay(
      List<UnsentNav> navs, Function<UnsentNav, Optional<String>> whatItMeansForThePublicNav) {
    Map<UnsentNav, Optional<String>> publicNavLines =
        navs.stream()
            .collect(
                toMap(
                    identity(),
                    whatItMeansForThePublicNav,
                    (first, second) -> first,
                    LinkedHashMap::new));
    return """
        🔴 NAV calculated on an earlier day but NOT sent to SEB.
        Until it reaches SEB, onboarding-service, R16, R45 and PEVA/RAVA use the fund's older NAV that SEB has%s.
        Either it is held for review (see its 🔴 HELD message in #nav-teated, and the funds@tuleva.ee review email if one was sent), or the email to SEB failed. Check #nav-teated for which.
        A release sends it either way (two approvers).
        %s"""
        .formatted(
            publicNavLines.values().stream().anyMatch(Optional::isPresent)
                ? ", except TKF100's website, issuing and redemptions (see under TKF100 below)"
                : "",
            publicNavLines.entrySet().stream()
                .map(entry -> reminded(entry.getKey(), entry.getValue()))
                .collect(joining("\n")));
  }

  private static String reminded(UnsentNav nav, Optional<String> whatItMeansForThePublicNav) {
    return "fund=%s, navDate=%s\n%s%s"
        .formatted(
            nav.fundCode(),
            nav.navDate(),
            whatItMeansForThePublicNav.map(line -> "   " + line + "\n").orElse(""),
            howToRelease(nav.fundCode(), nav.navDate()));
  }

  private static String fundCodesOf(List<UnsentNav> navs) {
    return navs.stream().map(UnsentNav::fundCode).collect(joining(", ", "[", "]"));
  }

  private static String howToRelease(List<UnsentNav> navs) {
    return navs.stream()
        .map(nav -> howToRelease(nav.fundCode(), nav.navDate()))
        .collect(joining("\n"));
  }

  private static String howToRelease(NavCalculationResult result) {
    return howToRelease(result.fund().getCode(), result.positionReportDate());
  }

  private static String howToRelease(String fundCode, LocalDate navDate) {
    return ("   agent-gateway nav_release (two ✅): fund=%s, navDate=%s\n"
            + "   Until agent-gateway has nav_release: GET /admin/nav/%s/%s shows the values to"
            + " approve; POST navPerUnit, aum and approvedBy to /admin/nav/%s/%s/release")
        .formatted(fundCode, navDate, fundCode, navDate, fundCode, navDate);
  }
}
