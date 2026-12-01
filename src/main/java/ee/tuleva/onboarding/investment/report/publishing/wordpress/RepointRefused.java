package ee.tuleva.onboarding.investment.report.publishing.wordpress;

import java.util.List;

public final class RepointRefused extends RuntimeException {

  private final List<String> reasons;

  public RepointRefused(String pageSlug, List<String> reasons) {
    super(
        "Not updating the fund page, it may link a newer report: pageSlug="
            + pageSlug
            + ", reasons="
            + reasons);
    this.reasons = List.copyOf(reasons);
  }

  List<String> reasons() {
    return reasons;
  }
}
