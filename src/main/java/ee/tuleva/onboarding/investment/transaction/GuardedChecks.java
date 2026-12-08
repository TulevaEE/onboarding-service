package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.CHECK_NOT_RUN;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;

@Slf4j
@NullMarked
final class GuardedChecks {

  private GuardedChecks() {}

  static List<PreTradeFinding> guarded(PreTradeCheck check, Supplier<List<PreTradeFinding>> run) {
    List<PreTradeFinding> notRun = new ArrayList<>();
    return attempted(check, run, notRun).orElse(notRun);
  }

  static <T> Optional<T> attempted(
      PreTradeCheck check, Supplier<T> run, List<PreTradeFinding> findings) {
    try {
      return Optional.of(run.get());
    } catch (RuntimeException e) {
      log.error("Pre-trade check could not run: check={}", check.code(), e);
      findings.add(
          PreTradeFinding.error(
              check,
              CHECK_NOT_RUN,
              null,
              "%s could not run, the draft cannot be confirmed: %s".formatted(check.code(), e)));
      return Optional.empty();
    }
  }
}
