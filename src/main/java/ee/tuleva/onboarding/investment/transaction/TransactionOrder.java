package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.OrderStatus.CANCELLED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.DISCARDED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.DRAFT;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SETTLED;
import static ee.tuleva.onboarding.time.ClockHolder.clock;
import static jakarta.persistence.EnumType.STRING;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Data
@Builder(toBuilder = true)
@Entity
@Table(name = "investment_transaction_order")
@AllArgsConstructor
@NoArgsConstructor
public class TransactionOrder {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne
  @JoinColumn(name = "batch_id", nullable = false)
  private TransactionBatch batch;

  @NotNull
  @Enumerated(STRING)
  @Column(name = "fund_code")
  private TulevaFund fund;

  @NotNull private String instrumentIsin;

  @NotNull
  @Enumerated(STRING)
  private TransactionType transactionType;

  @NotNull
  @Enumerated(STRING)
  private InstrumentType instrumentType;

  @Nullable private BigDecimal orderAmount;

  @Nullable private BigDecimal orderQuantity;

  @NotNull
  @Enumerated(STRING)
  private OrderVenue orderVenue;

  private @Nullable String traderId;

  @NotNull @Builder.Default private UUID orderUuid = UUID.randomUUID();

  @NotNull
  @Enumerated(STRING)
  @Builder.Default
  private OrderStatus orderStatus = DRAFT;

  @NotNull
  @Enumerated(STRING)
  @Builder.Default
  private OrderType orderType = OrderType.MOC;

  @Nullable private Instant orderTimestamp;

  @Nullable private LocalDate expectedSettlementDate;

  @Nullable private String comment;

  private Instant createdAt;

  @PrePersist
  protected void onCreate() {
    if (createdAt == null) {
      createdAt = clock().instant();
    }
  }

  void markSent(Instant sentAt, LocalDate settlementDate) {
    orderTimestamp = sentAt;
    expectedSettlementDate = settlementDate;
    orderStatus = SENT;
  }

  TransactionOrder copySentAt(Instant sentAt, LocalDate settlementDate) {
    TransactionOrder copy = toBuilder().build();
    copy.markSent(sentAt, settlementDate);
    return copy;
  }

  public boolean isCancelledOrDiscarded() {
    return orderStatus == CANCELLED || orderStatus == DISCARDED;
  }

  boolean isInMarket() {
    return orderStatus == EXECUTED || orderStatus == SETTLED;
  }
}
