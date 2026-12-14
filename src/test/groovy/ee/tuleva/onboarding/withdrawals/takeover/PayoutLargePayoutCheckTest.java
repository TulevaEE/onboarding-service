package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.mandate.details.BankAccountDetails.BankAccountType.ESTONIAN;
import static ee.tuleva.onboarding.pillar.Pillar.SECOND;
import static ee.tuleva.onboarding.pillar.Pillar.THIRD;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.aSignedPayoutBatch;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.mandate.details.BankAccountDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails.FundWithdrawalAmount;
import ee.tuleva.onboarding.pillar.Pillar;
import ee.tuleva.onboarding.withdrawals.takeover.PayoutLargePayoutCheck.LargePayoutMeasurement;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class PayoutLargePayoutCheckTest {

  private static final String WORLD_STOCKS = "EE3600109435";
  private static final String WORLD_BONDS = "EE3600109443";
  private static final String THIRD_PILLAR = "EE3600001707";

  private final PayoutLargePayoutCheck check =
      new PayoutLargePayoutCheck(
          new PayoutTakeoverProperties(
              Duration.ofHours(72), Duration.ofDays(30), 80, 2, Duration.ofSeconds(5), 2, 100));

  @Test
  void aSecondPillarWithdrawalOfMoreThanEightyPercentIsLarge() {
    assertThat(check.measure(withdrawing(withdrawal(SECOND, WORLD_STOCKS, 81))))
        .isEqualTo(new LargePayoutMeasurement(81, true));
  }

  @Test
  void aSecondPillarWithdrawalOfEightyPercentIsNotLarge() {
    assertThat(check.measure(withdrawing(withdrawal(SECOND, WORLD_STOCKS, 80))))
        .isEqualTo(new LargePayoutMeasurement(80, false));
  }

  @Test
  void aThirdPillarWithdrawalOfMoreThanEightyPercentIsLarge() {
    assertThat(check.measure(withdrawing(withdrawal(THIRD, THIRD_PILLAR, 81))))
        .isEqualTo(new LargePayoutMeasurement(81, true));
  }

  @Test
  void aThirdPillarWithdrawalIsJudgedByItsPercentageAndNotByItsUnits() {
    var manyUnits = new FundWithdrawalAmount(THIRD_PILLAR, 80, new BigDecimal("1000000000"));

    assertThat(check.measure(withdrawing(withdrawal(THIRD, manyUnits))))
        .isEqualTo(new LargePayoutMeasurement(80, false));
  }

  @Test
  void twoWithdrawalsOfFortyFivePercentFromTheSameFundAreLarge() {
    assertThat(
            check.measure(
                withdrawing(
                    withdrawal(SECOND, WORLD_STOCKS, 45), withdrawal(SECOND, WORLD_STOCKS, 45))))
        .isEqualTo(new LargePayoutMeasurement(90, true));
  }

  @Test
  void withdrawalsFromTheSameFundOfEightyPercentInTotalAreNotLarge() {
    assertThat(
            check.measure(
                withdrawing(
                    withdrawal(THIRD, THIRD_PILLAR, 10), withdrawal(THIRD, THIRD_PILLAR, 70))))
        .isEqualTo(new LargePayoutMeasurement(80, false));
  }

  @Test
  void withdrawalsOfFortyFivePercentFromDifferentFundsAreNotLarge() {
    assertThat(
            check.measure(
                withdrawing(
                    withdrawal(
                        SECOND,
                        new FundWithdrawalAmount(WORLD_STOCKS, 45, BigDecimal.ONE),
                        new FundWithdrawalAmount(WORLD_BONDS, 45, BigDecimal.ONE)))))
        .isEqualTo(new LargePayoutMeasurement(45, false));
  }

  @Test
  void theSameFundInTheOtherPillarIsAnotherFund() {
    assertThat(
            check.measure(
                withdrawing(
                    withdrawal(SECOND, WORLD_STOCKS, 45), withdrawal(THIRD, WORLD_STOCKS, 45))))
        .isEqualTo(new LargePayoutMeasurement(45, false));
  }

  @Test
  void aBatchWithoutAPartialWithdrawalIsNotLargeAndStillDetermined() {
    var measurement = check.measure(aSignedPayoutBatch().build());

    assertThat(measurement).isEqualTo(new LargePayoutMeasurement(null, false));
    assertThat(measurement.determinable()).isTrue();
  }

  @Test
  void theLargestCombinedPercentageIsRecorded() {
    var row = MandateBatchTakeoverCheck.builder();

    new LargePayoutMeasurement(81, true).recordIn(row);

    assertThat(row.build())
        .usingRecursiveComparison()
        .isEqualTo(MandateBatchTakeoverCheck.builder().maxWithdrawalPercentage(81).build());
  }

  private static SignedPayoutBatch withdrawing(PartialWithdrawalMandateDetails... withdrawals) {
    Map<Long, PartialWithdrawalMandateDetails> byMandateId = new TreeMap<>();
    for (int mandate = 0; mandate < withdrawals.length; mandate++) {
      byMandateId.put(mandate + 1L, withdrawals[mandate]);
    }
    return aSignedPayoutBatch().partialWithdrawals(byMandateId).build();
  }

  private static PartialWithdrawalMandateDetails withdrawal(
      Pillar pillar, String isin, int percentage) {
    return withdrawal(pillar, new FundWithdrawalAmount(isin, percentage, BigDecimal.ONE));
  }

  private static PartialWithdrawalMandateDetails withdrawal(
      Pillar pillar, FundWithdrawalAmount... amounts) {
    return new PartialWithdrawalMandateDetails(
        pillar, new BankAccountDetails(ESTONIAN, "EE111111111111111111"), List.of(amounts), "EST");
  }
}
