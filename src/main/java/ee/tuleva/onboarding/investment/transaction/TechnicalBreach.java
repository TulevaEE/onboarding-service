package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.CASH_AFTER_TRADES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.ERROR;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record TechnicalBreach(
    PreTradeFindingKind kind,
    @Nullable String isin,
    String reason,
    String markedBy,
    Instant markedAt) {

  private static final Set<PreTradeFindingKind> BREACHES_THAT_CAN_BE_TECHNICAL =
      Set.of(POSITION_LIMIT, CASH_AFTER_TRADES);

  static Optional<PreTradeFinding> warningFor(
      List<TechnicalBreach> marks, PreTradeFinding finding) {
    return marks.stream().flatMap(mark -> mark.warningFor(finding).stream()).findFirst();
  }

  static List<TechnicalBreach> replacingTheSameBreach(
      List<TechnicalBreach> marks, TechnicalBreach mark) {
    return Stream.concat(
            marks.stream().filter(earlier -> !earlier.sameBreachAs(mark)), Stream.of(mark))
        .toList();
  }

  boolean covers(PreTradeFinding finding) {
    return BREACHES_THAT_CAN_BE_TECHNICAL.contains(kind)
        && finding.is(ERROR)
        && finding.kind() == kind
        && Objects.equals(finding.isin(), isin);
  }

  Optional<PreTradeFinding> warningFor(PreTradeFinding finding) {
    if (!covers(finding)) {
      return Optional.empty();
    }
    return Optional.of(
        PreTradeFinding.warning(
            finding.check(),
            finding.kind(),
            finding.isin(),
            "Marked as a technical breach by %s: %s. %s"
                .formatted(markedBy, reason, finding.text())));
  }

  private boolean sameBreachAs(TechnicalBreach other) {
    return kind == other.kind && Objects.equals(isin, other.isin);
  }
}
