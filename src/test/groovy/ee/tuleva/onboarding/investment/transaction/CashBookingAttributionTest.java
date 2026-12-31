package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class CashBookingAttributionTest {

  private static final FundFill BKPT_BUY =
      new FundFill(
          751L,
          "IE00BKPTWY98",
          BUY,
          new BigDecimal("72017.97"),
          new BigDecimal("1017470.00"),
          "DLA751");
  private static final FundFill BFG1_BUY =
      new FundFill(
          752L,
          "IE00BFG1TM61",
          BUY,
          new BigDecimal("105375.50"),
          new BigDecimal("4149013.00"),
          "DLA752");
  private static final OpenTrade BKPT_LISTED = listed(BUY, "DLA751", "1017470.00");
  private static final OpenTrade BFG1_LISTED = listed(BUY, "DLA752", "4149013.00");
  private static final OpenTrade ETF_LISTED = listed(BUY, "DLA753", "1598052.46");

  @Test
  void payablesEqualToEveryListedBuy_bookEachFundFillsCashInTheReport() {
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BKPT_BUY, BFG1_BUY),
            tradeList(BKPT_LISTED, BFG1_LISTED, ETF_LISTED),
            new UnsettledTrades(new BigDecimal("6764535.46"), ZERO));

    assertThat(bookings)
        .isEqualTo(
            Map.of(
                751L, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH,
                752L, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH));
  }

  @Test
  void payablesShortByExactlyOneFundFill_leaveOnlyThatFillsCashToTheOrder() {
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BKPT_BUY, BFG1_BUY),
            tradeList(BKPT_LISTED, BFG1_LISTED, ETF_LISTED),
            new UnsettledTrades(new BigDecimal("2615522.46"), ZERO));

    assertThat(bookings)
        .isEqualTo(
            Map.of(
                751L, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH,
                752L, NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH));
  }

  @Test
  void aFillWhoseTotalSebDidNotList_leavesEveryFillOfItsSideUncertain() {
    var withoutTotal =
        new FundFill(752L, "IE00BFG1TM61", BUY, new BigDecimal("105375.50"), null, "DLA752");

    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BKPT_BUY, withoutTotal),
            tradeList(BKPT_LISTED, BFG1_LISTED, ETF_LISTED),
            new UnsettledTrades(new BigDecimal("2615522.46"), ZERO));

    assertThat(bookings)
        .isEqualTo(
            Map.of(
                751L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void payablesShortByAnAmountNoFundFillAddsUpTo_leaveEveryFillUncertain() {
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BKPT_BUY, BFG1_BUY),
            tradeList(BKPT_LISTED, BFG1_LISTED, ETF_LISTED),
            new UnsettledTrades(new BigDecimal("5000000.00"), ZERO));

    assertThat(bookings)
        .isEqualTo(
            Map.of(
                751L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void twoFundFillsUnderOneListedReference_leaveBothUncertainRatherThanCountTheTradeTwice() {
    var correction =
        new FundFill(
            759L,
            "IE00BFG1TM61",
            BUY,
            new BigDecimal("105375.50"),
            new BigDecimal("4149013.00"),
            "DLA752");

    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BFG1_BUY, correction),
            tradeList(BFG1_LISTED, listed(BUY, "DLA999", "4149013.00")),
            new UnsettledTrades(ZERO, ZERO));

    assertThat(bookings)
        .isEqualTo(
            Map.of(
                752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                759L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void aTradeListWithARowOfAnUnidentifiedClient_leavesEveryFillUncertain() {
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BKPT_BUY, BFG1_BUY),
            Optional.of(
                new OpenTrades(
                    List.of(BKPT_LISTED, BFG1_LISTED, ETF_LISTED), Set.of(), List.of("Unknown"))),
            new UnsettledTrades(new BigDecimal("6764535.46"), ZERO));

    assertThat(bookings)
        .isEqualTo(
            Map.of(
                751L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void payablesAboveTheListedBuys_leaveEveryFillUncertain() {
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BFG1_BUY),
            tradeList(BFG1_LISTED),
            new UnsettledTrades(new BigDecimal("5000000.00"), ZERO));

    assertThat(bookings)
        .isEqualTo(Map.of(752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void twoFundFillsOfTheSameAmountEitherOfWhichCouldBeMissing_leaveBothUncertain() {
    var twin =
        new FundFill(
            760L,
            "IE00BFG1TM61",
            BUY,
            new BigDecimal("105375.50"),
            new BigDecimal("4149013.00"),
            "DLA760");
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BFG1_BUY, twin),
            tradeList(BFG1_LISTED, listed(BUY, "DLA760", "4149013.00")),
            new UnsettledTrades(new BigDecimal("4149013.00"), ZERO));

    assertThat(bookings)
        .isEqualTo(
            Map.of(
                752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                760L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void aFundFillSebsTradeListDoesNotCarry_leavesTheSidesFillsUncertain() {
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BFG1_BUY),
            tradeList(ETF_LISTED),
            new UnsettledTrades(new BigDecimal("1598052.46"), ZERO));

    assertThat(bookings)
        .isEqualTo(Map.of(752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void noTradeListForThePositionDate_leavesEveryFillUncertain() {
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BFG1_BUY),
            Optional.empty(),
            new UnsettledTrades(new BigDecimal("4149013.00"), ZERO));

    assertThat(bookings)
        .isEqualTo(Map.of(752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void aTradeListWithAnUnreadableRowOfTheFund_leavesEveryFillUncertain() {
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BFG1_BUY),
            Optional.of(new OpenTrades(List.of(BFG1_LISTED), Set.of(TUK75), List.of())),
            new UnsettledTrades(new BigDecimal("4149013.00"), ZERO));

    assertThat(bookings)
        .isEqualTo(Map.of(752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void aFundSaleIsJudgedAgainstTheReceivablesAndTheListedSalesOnly() {
    var sale =
        new FundFill(
            770L,
            "IE00BFG1TM61",
            SELL,
            new BigDecimal("1000"),
            new BigDecimal("39000.00"),
            "DLA770");
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(sale),
            tradeList(listed(SELL, "DLA770", "39000.00"), ETF_LISTED),
            new UnsettledTrades(new BigDecimal("1598052.46"), ZERO));

    assertThat(bookings).isEqualTo(Map.of(770L, NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH));
  }

  @Test
  void anotherListedSaleOfTheSameTotalCouldBeTheOneTheReceivablesMiss_soTheFillStaysUncertain() {
    var sale =
        new FundFill(
            770L,
            "IE00BFG1TM61",
            SELL,
            new BigDecimal("4000"),
            new BigDecimal("100000.00"),
            "DLA770");

    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(sale),
            tradeList(listed(SELL, "DLA770", "100000.00"), listed(SELL, "DLA771", "100000.00")),
            new UnsettledTrades(ZERO, new BigDecimal("100000.00")));

    assertThat(bookings)
        .isEqualTo(Map.of(770L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void aListedTradeWithoutAFundFillThatAloneExplainsTheGap_leavesTheFillsCashInTheReport() {
    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BFG1_BUY),
            tradeList(BFG1_LISTED, ETF_LISTED),
            new UnsettledTrades(new BigDecimal("4149013.00"), ZERO));

    assertThat(bookings).isEqualTo(Map.of(752L, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH));
  }

  @Test
  void moreListedTradesThanTheGapIsSearchedAmong_leaveEveryFillUncertain() {
    var manyEtfs =
        IntStream.rangeClosed(1, 17)
            .mapToObj(index -> listed(BUY, "DLA8" + index, "1000.00"))
            .toList();

    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(BFG1_BUY),
            Optional.of(
                new OpenTrades(
                    Stream.concat(Stream.of(BFG1_LISTED), manyEtfs.stream()).toList(),
                    Set.of(),
                    List.of())),
            new UnsettledTrades(new BigDecimal("17000.00"), ZERO));

    assertThat(bookings)
        .isEqualTo(Map.of(752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void aFillWhoseAmountSebCorrectedAfterTheListing_leavesTheSidesFillsUncertain() {
    var corrected =
        new FundFill(
            752L,
            "IE00BFG1TM61",
            BUY,
            new BigDecimal("105375.50"),
            new BigDecimal("4249013.00"),
            "DLA752");

    var bookings =
        CashBookingAttribution.of(
            TUK75,
            List.of(corrected),
            tradeList(BFG1_LISTED, ETF_LISTED),
            new UnsettledTrades(new BigDecimal("5747065.46"), ZERO));

    assertThat(bookings)
        .isEqualTo(Map.of(752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  private static Optional<OpenTrades> tradeList(OpenTrade... trades) {
    return Optional.of(new OpenTrades(List.of(trades), Set.of(), List.of()));
  }

  private static OpenTrade listed(TransactionType side, String reference, String total) {
    return new OpenTrade(TUK75, side, new BigDecimal(total), reference, null, null, null, null);
  }
}
