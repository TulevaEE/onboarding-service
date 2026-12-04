package ee.tuleva.onboarding.investment.transaction;

import java.util.Locale;
import org.jspecify.annotations.NullMarked;

@NullMarked
record DashboardPackage(
    String packageId, long packageVersion, String firstConfirmedBy, String operatorStatementId) {

  boolean wasFirstConfirmedBy(String email) {
    return firstConfirmedBy.toLowerCase(Locale.ROOT).equals(email.toLowerCase(Locale.ROOT));
  }
}
