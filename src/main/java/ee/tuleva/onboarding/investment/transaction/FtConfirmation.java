package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.FtConfirmationType.CANCELLATION;
import static ee.tuleva.onboarding.investment.transaction.FtConfirmationType.NORMAL;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record FtConfirmation(
    @NotNull TulevaFund fund,
    @NotBlank String isin,
    @NotNull LocalDate tradeDate,
    @NotNull BigDecimal quantity,
    @NotNull BigDecimal grossPrice,
    FtConfirmationType type,
    @Nullable String account,
    boolean suppressed,
    @Nullable String allocationId) {

  public FtConfirmation {
    if (type == null) {
      type = NORMAL;
    }
  }

  @JsonCreator
  public FtConfirmation(
      @JsonProperty("fund") TulevaFund fund,
      @JsonProperty("isin") String isin,
      @JsonProperty("tradeDate") LocalDate tradeDate,
      @JsonProperty("quantity") BigDecimal quantity,
      @JsonProperty("grossPrice") BigDecimal grossPrice,
      @JsonProperty("type") @Nullable FtConfirmationType type,
      @JsonProperty("account") @Nullable String account,
      @JsonProperty("suppressed") @Nullable Boolean suppressed,
      @JsonProperty("allocationId") @Nullable String allocationId) {
    this(
        fund,
        isin,
        tradeDate,
        quantity,
        grossPrice,
        type == null ? NORMAL : type,
        account,
        Boolean.TRUE.equals(suppressed),
        allocationId);
  }

  public FtConfirmation(
      TulevaFund fund,
      String isin,
      LocalDate tradeDate,
      BigDecimal quantity,
      BigDecimal grossPrice,
      FtConfirmationType type,
      @Nullable String account,
      boolean suppressed) {
    this(fund, isin, tradeDate, quantity, grossPrice, type, account, suppressed, null);
  }

  public FtConfirmation(
      TulevaFund fund,
      String isin,
      LocalDate tradeDate,
      BigDecimal quantity,
      BigDecimal grossPrice) {
    this(fund, isin, tradeDate, quantity, grossPrice, NORMAL, null, false, null);
  }

  public FtConfirmation(
      TulevaFund fund,
      String isin,
      LocalDate tradeDate,
      BigDecimal quantity,
      BigDecimal grossPrice,
      FtConfirmationType type,
      @Nullable String account) {
    this(fund, isin, tradeDate, quantity, grossPrice, type, account, false, null);
  }

  public FtConfirmation withAllocationId(String allocationId) {
    return new FtConfirmation(
        fund, isin, tradeDate, quantity, grossPrice, type, account, suppressed, allocationId);
  }

  public boolean isCancellation() {
    return type == CANCELLATION;
  }

  public boolean isCancelledBy(FtConfirmation other) {
    return type == NORMAL && other.isCancellation() && describesTheSameTradeAs(other);
  }

  public boolean isNewConfirmationAfter(FtConfirmation cancellation) {
    return type == NORMAL
        && cancellation.isCancellation()
        && isForTheSameFundAndDayAs(cancellation);
  }

  public boolean isTheSameConfirmationAs(FtConfirmation other) {
    return type == other.type && describesTheSameTradeAs(other);
  }

  private boolean describesTheSameTradeAs(FtConfirmation other) {
    return isForTheSameFundAndDayAs(other)
        && quantity.compareTo(other.quantity) == 0
        && grossPrice.compareTo(other.grossPrice) == 0;
  }

  private boolean isForTheSameFundAndDayAs(FtConfirmation other) {
    return fund == other.fund && isin.equals(other.isin) && tradeDate.equals(other.tradeDate);
  }

  public String cancellationSignature() {
    return String.join(
        "|",
        isin,
        account == null ? "" : account,
        tradeDate.toString(),
        grossPrice.toPlainString());
  }
}
