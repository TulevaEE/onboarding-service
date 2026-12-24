package ee.tuleva.onboarding.investment.transaction;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;
import static ee.tuleva.onboarding.investment.transaction.BreachMarkType.REAL_REBALANCE_FOLLOWS;
import static ee.tuleva.onboarding.investment.transaction.BreachMarkType.TECHNICAL;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.CASH_AFTER_TRADES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.ERROR;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record BreachMark(
    BreachMarkType type,
    PreTradeFindingKind kind,
    @Nullable String isin,
    String reason,
    @JsonInclude(NON_NULL) @Nullable LocalDate firstDetectedOn,
    @JsonInclude(NON_NULL) @Nullable LocalDate rebalanceDueOn,
    @JsonInclude(NON_NULL) @Nullable LocalDate rebalanceOn,
    String markedBy,
    Instant markedAt) {

  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final BreachMarkType ONLY_TYPE_BEFORE_REAL_BREACHES_WERE_MARKED = TECHNICAL;
  private static final Set<PreTradeFindingKind> BREACHES_THAT_CAN_BE_TECHNICAL =
      Set.of(POSITION_LIMIT, CASH_AFTER_TRADES);
  private static final Set<PreTradeFindingKind> BREACHES_A_REBALANCE_REMOVES =
      Set.of(POSITION_LIMIT);

  public BreachMark {
    type = requireNonNullElse(type, ONLY_TYPE_BEFORE_REAL_BREACHES_WERE_MARKED);
    if (type == REAL_REBALANCE_FOLLOWS) {
      requireNonNull(firstDetectedOn, "A real breach is marked with the day it was first detected");
      requireNonNull(rebalanceDueOn, "A real breach is marked with the deadline of its Rebalance");
      requireNonNull(rebalanceOn, "A real breach is marked with the day its Rebalance follows");
    }
  }

  static BreachMark technical(
      PreTradeFindingKind kind,
      @Nullable String isin,
      String reason,
      String markedBy,
      Instant markedAt) {
    return new BreachMark(TECHNICAL, kind, isin, reason, null, null, null, markedBy, markedAt);
  }

  static BreachMark realWithRebalanceOn(
      LocalDate rebalanceOn,
      RebalanceDeadline deadline,
      String isin,
      String reason,
      String markedBy,
      Instant markedAt) {
    return new BreachMark(
        REAL_REBALANCE_FOLLOWS,
        POSITION_LIMIT,
        isin,
        reason,
        deadline.firstDetectedOn(),
        deadline.dueOn(),
        rebalanceOn,
        markedBy,
        markedAt);
  }

  static Optional<PreTradeFinding> warningFor(List<BreachMark> marks, PreTradeFinding finding) {
    return marks.stream().flatMap(mark -> mark.warningFor(finding).stream()).findFirst();
  }

  static List<BreachMark> replacingTheSameBreach(List<BreachMark> marks, BreachMark mark) {
    return Stream.concat(
            marks.stream().filter(earlier -> !earlier.sameBreachAs(mark)), Stream.of(mark))
        .toList();
  }

  boolean appliesTo(List<TransactionOrder> orders) {
    return switch (type) {
      case TECHNICAL -> true;
      case REAL_REBALANCE_FOLLOWS -> orders.stream().noneMatch(this::buysTheBreachedInstrument);
    };
  }

  boolean covers(PreTradeFinding finding) {
    return breachesThisTypeCovers().contains(kind)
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
            "%s: %s. %s".formatted(markedAs(), reason, finding.text())));
  }

  private String markedAs() {
    return switch (type) {
      case TECHNICAL -> "Marked as a technical breach by " + markedBy;
      case REAL_REBALANCE_FOLLOWS ->
          markedReal(
              requireNonNull(firstDetectedOn),
              requireNonNull(rebalanceDueOn),
              requireNonNull(rebalanceOn));
    };
  }

  private String markedReal(LocalDate detectedOn, LocalDate dueOn, LocalDate followsOn) {
    String marked =
        "Marked as a real breach by %s, first detected on %s, Rebalance follows on %s"
            .formatted(markedBy, detectedOn.format(DATE), followsOn.format(DATE));
    return followsOn.isAfter(dueOn)
        ? "%s, after its deadline of %s passed".formatted(marked, dueOn.format(DATE))
        : marked;
  }

  private Set<PreTradeFindingKind> breachesThisTypeCovers() {
    return switch (type) {
      case TECHNICAL -> BREACHES_THAT_CAN_BE_TECHNICAL;
      case REAL_REBALANCE_FOLLOWS -> BREACHES_A_REBALANCE_REMOVES;
    };
  }

  private boolean buysTheBreachedInstrument(TransactionOrder order) {
    return order.getTransactionType() == BUY && order.getInstrumentIsin().equals(isin);
  }

  private boolean sameBreachAs(BreachMark other) {
    return kind == other.kind && Objects.equals(isin, other.isin);
  }
}
