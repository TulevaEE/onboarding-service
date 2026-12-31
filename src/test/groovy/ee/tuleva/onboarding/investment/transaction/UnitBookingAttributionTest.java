package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class UnitBookingAttributionTest {

  private static final String BFG1 = "IE00BFG1TM61";
  private static final FundFill BUY_FILL =
      new FundFill(
          752L, BFG1, BUY, new BigDecimal("105375.50"), new BigDecimal("1000000.00"), "DLA752");

  @Test
  void buysAndSalesOfOneIsin_leaveEveryFillUncertainBecauseABookedPairCancelsOut() {
    var bookedBuy =
        new FundFill(
            751L, BFG1, BUY, new BigDecimal("100000"), new BigDecimal("2000000.00"), "DLA751");
    var bookedSale =
        new FundFill(
            770L, BFG1, SELL, new BigDecimal("100000"), new BigDecimal("2000000.00"), "DLA770");
    var missingBuy =
        new FundFill(
            752L, BFG1, BUY, new BigDecimal("50000"), new BigDecimal("900000.00"), "DLA752");

    assertThat(
            UnitBookingAttribution.of(
                List.of(bookedBuy, bookedSale, missingBuy),
                Set.of(),
                Optional.of(Map.of(BFG1, new BigDecimal("150000"))),
                Map.of(BFG1, new BigDecimal("150000"))))
        .isEqualTo(
            Map.of(
                751L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                770L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void aFillTooSmallToTellFromTheRounding_leavesTheFillUncertain() {
    var tinyFill =
        new FundFill(752L, BFG1, BUY, new BigDecimal("1.5"), new BigDecimal("30.00"), "DLA752");

    assertThat(
            UnitBookingAttribution.of(
                List.of(tinyFill),
                Set.of(),
                Optional.of(Map.of(BFG1, new BigDecimal("18811874.0"))),
                Map.of(BFG1, new BigDecimal("18811874.1"))))
        .isEqualTo(Map.of(752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void aFillWhoseUnitsSebDidNotList_leavesEveryFillOfItsIsinUncertain() {
    var withoutUnits = new FundFill(751L, BFG1, BUY, null, new BigDecimal("500000.00"), "DLA751");

    assertThat(
            UnitBookingAttribution.of(
                List.of(BUY_FILL, withoutUnits),
                Set.of(),
                Optional.of(Map.of(BFG1, new BigDecimal("8706778.11"))),
                Map.of(BFG1, new BigDecimal("8812153.61"))))
        .isEqualTo(
            Map.of(
                752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                751L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void holdingGrownByTheFilledUnits_booksTheFillsUnitsInTheReport() {
    assertThat(
            UnitBookingAttribution.of(
                List.of(BUY_FILL),
                Set.of(),
                Optional.of(Map.of(BFG1, new BigDecimal("8706778.11"))),
                Map.of(BFG1, new BigDecimal("8812153.61"))))
        .isEqualTo(Map.of(752L, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH));
  }

  @Test
  void holdingUnchanged_leavesTheFillsUnitsOutOfTheReport() {
    assertThat(
            UnitBookingAttribution.of(
                List.of(BUY_FILL),
                Set.of(),
                Optional.of(Map.of(BFG1, new BigDecimal("8706778.11"))),
                Map.of(BFG1, new BigDecimal("8706778.11"))))
        .isEqualTo(Map.of(752L, NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH));
  }

  @Test
  void holdingChangedByAnythingElse_leavesTheFillUncertain() {
    assertThat(
            UnitBookingAttribution.of(
                List.of(BUY_FILL),
                Set.of(),
                Optional.of(Map.of(BFG1, new BigDecimal("8706778.11"))),
                Map.of(BFG1, new BigDecimal("8750000.00"))))
        .isEqualTo(Map.of(752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void aHoldingFirstReportedWithTheFill_booksTheFillsUnitsInTheReport() {
    assertThat(
            UnitBookingAttribution.of(
                List.of(BUY_FILL),
                Set.of(),
                Optional.of(Map.of()),
                Map.of(BFG1, new BigDecimal("105375.50"))))
        .isEqualTo(Map.of(752L, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH));
  }

  @Test
  void aSaleTheReportDeducted_booksTheFillsUnitsInTheReport() {
    var sale =
        new FundFill(
            770L, BFG1, SELL, new BigDecimal("23586"), new BigDecimal("1000000.00"), "DLA770");

    assertThat(
            UnitBookingAttribution.of(
                List.of(sale),
                Set.of(),
                Optional.of(Map.of(BFG1, new BigDecimal("100000"))),
                Map.of(BFG1, new BigDecimal("76414"))))
        .isEqualTo(Map.of(770L, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH));
  }

  @Test
  void aHoldingAFillReportedOnAnEarlierDayMayAlsoHaveMoved_leavesTheFillUncertain() {
    assertThat(
            UnitBookingAttribution.of(
                List.of(BUY_FILL),
                Set.of(BFG1),
                Optional.of(Map.of(BFG1, new BigDecimal("8706778.11"))),
                Map.of(BFG1, new BigDecimal("8706778.11"))))
        .isEqualTo(Map.of(752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void noEarlierReport_leavesTheFillUncertain() {
    assertThat(
            UnitBookingAttribution.of(
                List.of(BUY_FILL),
                Set.of(),
                Optional.empty(),
                Map.of(BFG1, new BigDecimal("105375.50"))))
        .isEqualTo(Map.of(752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  @Test
  void aBuyAndASaleThatNetToNothing_leaveBothUncertain() {
    var sale =
        new FundFill(
            770L, BFG1, SELL, new BigDecimal("105375.50"), new BigDecimal("1000000.00"), "DLA770");

    assertThat(
            UnitBookingAttribution.of(
                List.of(BUY_FILL, sale),
                Set.of(),
                Optional.of(Map.of(BFG1, new BigDecimal("100000"))),
                Map.of(BFG1, new BigDecimal("100000"))))
        .isEqualTo(
            Map.of(
                752L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                770L, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }
}
