package ee.tuleva.onboarding.investment.transaction.export;

import java.util.List;
import org.jspecify.annotations.Nullable;

public record OrderEmailDraft(
    OrderEmail kind,
    List<String> to,
    List<String> cc,
    @Nullable String subject,
    String attachmentFileName,
    @Nullable String text,
    List<Problem> problems) {

  public OrderEmailDraft {
    to = List.copyOf(to);
    cc = List.copyOf(cc);
    problems = List.copyOf(problems);
  }

  public enum Problem {
    NO_RECIPIENTS,
    NO_SUBJECT,
    NO_TEXT,
    NOT_ONE_ORDER_TYPE
  }
}
