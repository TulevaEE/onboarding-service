package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.time.ClockHolder.clock;
import static jakarta.persistence.EnumType.STRING;
import static org.hibernate.type.SqlTypes.JSON;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.jspecify.annotations.Nullable;

@Data
@Builder
@Entity
@Table(name = "investment_transaction_command")
@AllArgsConstructor
@NoArgsConstructor
public class TransactionCommand {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @NotNull
  @Enumerated(STRING)
  @Column(name = "fund_code")
  private TulevaFund fund;

  @Nullable
  @Enumerated(STRING)
  private TransactionMode mode;

  @Nullable
  @Enumerated(STRING)
  private SuggestedMode suggestedMode;

  @NotNull private LocalDate asOfDate;

  @Nullable private BigDecimal cash;

  @Nullable private String cashComment;

  @Builder.Default
  @JdbcTypeCode(JSON)
  private Map<String, Object> manualAdjustments = Map.of();

  @Builder.Default
  @JdbcTypeCode(JSON)
  private Set<String> excludeIsins = Set.of();

  @Builder.Default
  @JdbcTypeCode(JSON)
  private List<PriceOverride> prices = List.of();

  @Nullable
  @JdbcTypeCode(JSON)
  private AcceptedHoldingDifferences acceptedHoldingDifferences;

  @NotNull
  @Enumerated(STRING)
  @Builder.Default
  private PriceDateRule priceDateRule = PriceDateRule.FRESHEST_PER_INSTRUMENT;

  @Builder.Default
  @JdbcTypeCode(JSON)
  private List<PriceDeviationConfirmation> confirmedPriceDeviations = List.of();

  @Builder.Default
  @JdbcTypeCode(JSON)
  private List<VenueOverride> venueOverrides = List.of();

  @Builder.Default
  @JdbcTypeCode(JSON)
  @Column(name = "technical_breaches")
  private List<BreachMark> breachMarks = List.of();

  @NotNull
  @Enumerated(STRING)
  @Builder.Default
  private CommandStatus status = CommandStatus.PENDING;

  @Nullable private String errorMessage;

  @Nullable private String actor;

  @Nullable private Long batchId;

  @Nullable private Instant createdAt;

  @Nullable private Instant processedAt;

  static TransactionCommand requested(CreateTransactionCommandRequest request, String actor) {
    Map<String, Object> manualAdjustments = request.manualAdjustments();
    CashOverride cash = request.cash();
    Set<String> excludeIsins = request.excludeIsins();
    List<PriceOverride> prices = request.prices();
    PriceDateRule priceDateRule = request.priceDateRule();
    List<PriceDeviationConfirmation> confirmedPriceDeviations = request.confirmedPriceDeviations();
    List<VenueOverride> venueOverrides = request.venueOverrides();
    return TransactionCommand.builder()
        .fund(request.fund())
        .mode(request.mode())
        .asOfDate(request.asOfDate())
        .manualAdjustments(manualAdjustments == null ? Map.of() : manualAdjustments)
        .cash(cash == null ? null : cash.amount())
        .cashComment(cash == null ? null : cash.comment())
        .excludeIsins(excludeIsins == null ? Set.of() : Set.copyOf(excludeIsins))
        .prices(prices == null ? List.of() : List.copyOf(prices))
        .acceptedHoldingDifferences(request.acceptedHoldingDifferences())
        .priceDateRule(
            priceDateRule == null ? PriceDateRule.FRESHEST_PER_INSTRUMENT : priceDateRule)
        .confirmedPriceDeviations(
            confirmedPriceDeviations == null ? List.of() : List.copyOf(confirmedPriceDeviations))
        .venueOverrides(venueOverrides == null ? List.of() : List.copyOf(venueOverrides))
        .actor(actor)
        .status(CommandStatus.PROCESSING)
        .build();
  }

  Optional<BigDecimal> cashWithItsSource() {
    if (cash != null && (cashComment == null || cashComment.isBlank())) {
      throw new IllegalStateException(
          "A cash figure needs a comment saying where it comes from: commandId=" + id);
    }
    return Optional.ofNullable(cash);
  }

  String actorOrSystem() {
    return actor == null ? "system" : actor;
  }

  List<PriceDeviationConfirmation> sortedConfirmedPriceDeviations() {
    return confirmedPriceDeviations.stream()
        .sorted(Comparator.comparing(PriceDeviationConfirmation::isin))
        .toList();
  }

  BeforeTheRun beforeTheRun() {
    return new BeforeTheRun(mode, suggestedMode);
  }

  void undoTheRun(BeforeTheRun before) {
    mode = before.mode();
    suggestedMode = before.suggestedMode();
    batchId = null;
  }

  record BeforeTheRun(@Nullable TransactionMode mode, @Nullable SuggestedMode suggestedMode) {}

  List<VenueOverride> sortedVenueOverrides() {
    return venueOverrides.stream().sorted(Comparator.comparing(VenueOverride::isin)).toList();
  }

  List<String> sortedExcludeIsins() {
    return excludeIsins.stream().sorted().toList();
  }

  @PrePersist
  protected void onCreate() {
    if (createdAt == null) {
      createdAt = clock().instant();
    }
  }
}
