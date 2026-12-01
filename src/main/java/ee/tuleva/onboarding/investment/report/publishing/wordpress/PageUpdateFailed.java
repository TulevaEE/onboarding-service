package ee.tuleva.onboarding.investment.report.publishing.wordpress;

import java.util.List;

public abstract sealed class PageUpdateFailed extends RuntimeException
    permits PageUpdateFailed.LeftUnchanged,
        PageUpdateFailed.Refused,
        PageUpdateFailed.NotLinked,
        PageUpdateFailed.LinkUnknown {

  private final String failedBecause;
  private final List<String> reasonsNotToRepoint;

  private PageUpdateFailed(String outcome, String pageSlug, RuntimeException decidingFailure) {
    super(
        "Fund page update failed: outcome=" + outcome + ", pageSlug=" + pageSlug, decidingFailure);
    this.failedBecause = InnermostCause.nameOf(decidingFailure);
    this.reasonsNotToRepoint =
        decidingFailure instanceof RepointRefused refused ? refused.reasons() : List.of();
  }

  public String failedBecause() {
    return failedBecause;
  }

  public List<String> reasonsNotToRepoint() {
    return reasonsNotToRepoint;
  }

  public static final class LeftUnchanged extends PageUpdateFailed {

    public LeftUnchanged(String pageSlug, RuntimeException lockLost) {
      super("left unchanged", pageSlug, lockLost);
    }
  }

  public static final class Refused extends PageUpdateFailed {

    public Refused(String pageSlug, RepointRefused refusal) {
      super("refused", pageSlug, refusal);
    }
  }

  public static final class NotLinked extends PageUpdateFailed {

    public NotLinked(String pageSlug, RuntimeException decidingFailure) {
      super("not linked", pageSlug, decidingFailure);
    }
  }

  public static final class LinkUnknown extends PageUpdateFailed {

    public LinkUnknown(String pageSlug, RuntimeException decidingFailure) {
      super("link unknown", pageSlug, decidingFailure);
    }
  }
}
