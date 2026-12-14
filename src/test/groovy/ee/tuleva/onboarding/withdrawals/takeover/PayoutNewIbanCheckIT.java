package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.analytics.AnalyticsThirdPillarTransaction.OWN_CONTRIBUTION_SOURCE;
import static ee.tuleva.onboarding.mandate.batch.MandateBatchStatus.SIGNED;
import static ee.tuleva.onboarding.mandate.details.BankAccountDetails.BankAccountType.ESTONIAN;
import static ee.tuleva.onboarding.pillar.Pillar.THIRD;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.PROCESSED;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.SIGNED_AT;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.aSignedPayoutBatch;
import static java.time.temporal.ChronoUnit.DAYS;
import static java.time.temporal.ChronoUnit.HOURS;
import static java.time.temporal.ChronoUnit.MICROS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.EnumSource.Mode.EXCLUDE;

import ee.tuleva.onboarding.country.Country;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.batch.MandateBatch;
import ee.tuleva.onboarding.mandate.details.BankAccountDetails;
import ee.tuleva.onboarding.mandate.details.FundPensionOpeningMandateDetails;
import ee.tuleva.onboarding.mandate.details.FundPensionOpeningMandateDetails.FundPensionDuration;
import ee.tuleva.onboarding.mandate.details.MandateDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails.FundWithdrawalAmount;
import ee.tuleva.onboarding.savings.SavingsFundIbans;
import ee.tuleva.onboarding.savings.fund.OwnDepositHistory;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.withdrawals.takeover.PayoutNewIbanCheck.NewIbanMeasurement;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
@Import({
  PayoutNewIbanCheck.class,
  EarlierPayoutIbans.class,
  SavingsFundIbans.class,
  OwnDepositHistory.class,
  ThirdPillarTransactionIbans.class,
  PayoutTakeoverConfiguration.class
})
class PayoutNewIbanCheckIT {

  private static final String SIGNER_CODE = "38812121215";
  private static final String OTHER_PERSON_CODE = "38501010002";
  private static final String PAYOUT_IBAN = "EE471000001020145685";
  private static final String OTHER_IBAN = "EE442200221092874625";
  private static final Instant A_YEAR_BEFORE = SIGNED_AT.minus(365, DAYS);
  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final LocalDate SIGNING_DAY = LocalDate.ofInstant(SIGNED_AT, TALLINN);
  private static final LocalDate SAME_DAY = SIGNING_DAY.minusDays(10);
  private static final long PAYOUT_MANDATE_ID = 101L;
  private static final long OTHER_PAYOUT_MANDATE_ID = 102L;

  @Autowired PayoutNewIbanCheck check;
  @Autowired TestEntityManager entityManager;
  @Autowired JdbcClient jdbcClient;

  @Test
  void aPayoutIbanFirstSentToEpisWithinThirtyDaysAfterAnotherIbanIsNew() {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, OTHER_IBAN, A_YEAR_BEFORE);
    acceptedPayout(signer, PAYOUT_IBAN, SIGNED_AT.minus(29, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(SIGNED_AT.minus(29, DAYS), A_YEAR_BEFORE, true));
  }

  @Test
  void aPayoutIbanFirstSentExactlyThirtyDaysBeforeSigningIsStillNew() {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, OTHER_IBAN, A_YEAR_BEFORE);
    acceptedPayout(signer, PAYOUT_IBAN, SIGNED_AT.minus(30, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)).fires()).isTrue();
  }

  @Test
  void aPayoutIbanFirstSentThirtyOneDaysBeforeSigningIsNotNew() {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, OTHER_IBAN, A_YEAR_BEFORE);
    acceptedPayout(signer, PAYOUT_IBAN, SIGNED_AT.minus(31, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(SIGNED_AT.minus(31, DAYS), A_YEAR_BEFORE, false));
  }

  @Test
  void aPayoutIbanIsSeenWhenItsPayoutWasSentToEpisNotWhenTheMandateWasCreated() {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, OTHER_IBAN, A_YEAR_BEFORE);
    var mandate = payoutMandate(signer, withdrawalTo(PAYOUT_IBAN), SIGNED_AT.minus(90, DAYS));
    process(mandate, true, SIGNED_AT.minus(10, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(SIGNED_AT.minus(10, DAYS), A_YEAR_BEFORE, true));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(booleans = false)
  void aPayoutEpisDidNotAcceptIsNoSighting(@Nullable Boolean successful) {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, OTHER_IBAN, A_YEAR_BEFORE);
    var mandate = payoutMandate(signer, withdrawalTo(PAYOUT_IBAN), SIGNED_AT.minus(90, DAYS));
    process(mandate, successful, SIGNED_AT.minus(90, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(null, A_YEAR_BEFORE, true));
  }

  @Test
  void aPayoutIbanNeverSeenBeforeIsNewForSomeoneWhoPaidIntoTheSavingsFundFromAnother() {
    var signer = persistedUser(SIGNER_CODE);
    ownDeposit(SIGNER_CODE, OTHER_IBAN, A_YEAR_BEFORE);

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(null, A_YEAR_BEFORE, true));
  }

  @Test
  void aPayoutIbanFirstPaidOutToBySavingsFundRedemptionWithinThirtyDaysIsNew() {
    var signer = persistedUser(SIGNER_CODE);
    ownDeposit(SIGNER_CODE, OTHER_IBAN, A_YEAR_BEFORE);
    redemption(signer, SIGNER_CODE, PAYOUT_IBAN, PROCESSED, SIGNED_AT.minus(10, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(SIGNED_AT.minus(10, DAYS), A_YEAR_BEFORE, true));
  }

  @Test
  void aRedemptionIsASightingFromWhenItWasPaidOutNotWhenItWasRequested() {
    var signer = persistedUser(SIGNER_CODE);
    ownDeposit(SIGNER_CODE, OTHER_IBAN, A_YEAR_BEFORE);
    redemption(
        signer,
        SIGNER_CODE,
        PAYOUT_IBAN,
        PROCESSED,
        SIGNED_AT.minus(90, DAYS),
        SIGNED_AT.minus(10, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(SIGNED_AT.minus(10, DAYS), A_YEAR_BEFORE, true));
  }

  @ParameterizedTest
  @EnumSource(value = RedemptionRequest.Status.class, mode = EXCLUDE, names = "PROCESSED")
  void aRedemptionThatWasNotPaidOutIsNoSighting(RedemptionRequest.Status status) {
    var signer = persistedUser(SIGNER_CODE);
    ownDeposit(SIGNER_CODE, OTHER_IBAN, A_YEAR_BEFORE);
    redemption(signer, SIGNER_CODE, PAYOUT_IBAN, status, SIGNED_AT.minus(90, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(null, A_YEAR_BEFORE, true));
  }

  @Test
  void aPaidOutRedemptionWithoutAPayoutTimeIsNoSighting() {
    var signer = persistedUser(SIGNER_CODE);
    ownDeposit(SIGNER_CODE, OTHER_IBAN, A_YEAR_BEFORE);
    redemption(signer, SIGNER_CODE, PAYOUT_IBAN, PROCESSED, SIGNED_AT.minus(90, DAYS), null);

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(null, A_YEAR_BEFORE, true));
  }

  @ParameterizedTest
  @CsvSource({"Märkimine, Osakute väljalase isikult laekumiste alusel", "Lunastamine, Lunastamine"})
  void aThirdPillarContributionOrPayoutWithThePayoutIbanMakesItNotNew(String type, String source) {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, OTHER_IBAN, A_YEAR_BEFORE);
    thirdPillarTransaction(
        SIGNER_CODE, type, source, SIGNER_CODE, PAYOUT_IBAN, SIGNING_DAY.minusDays(60));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(startInTallinn(SIGNING_DAY.minusDays(60)), A_YEAR_BEFORE, false));
  }

  @Test
  void aPayoutIbanNeverSeenBeforeIsNewForSomeoneWhoPaidIntoTheThirdPillarFromAnother() {
    var signer = persistedUser(SIGNER_CODE);
    thirdPillarContribution(SIGNER_CODE, OTHER_IBAN, SIGNING_DAY.minusDays(60));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(null, lastMicrosecondInTallinn(SIGNING_DAY.minusDays(60)), true));
  }

  @ParameterizedTest
  @CsvSource({
    "Osakute väljalase tööandjalt laekumiste alusel, 10000199",
    "Osakute väljalase isikult laekumiste alusel, 38501010002"
  })
  void anEmployersOrAnotherPayersThirdPillarContributionAccountIsNoSighting(
      String source, String payerCode) {
    var signer = persistedUser(SIGNER_CODE);
    thirdPillarTransaction(
        SIGNER_CODE, "Märkimine", source, payerCode, OTHER_IBAN, SIGNING_DAY.minusDays(60));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN))).isEqualTo(measured(null, null, false));
  }

  @Test
  void theSignersOwnCodeWrittenWithSpacesIsStillTheirOwnAccount() {
    var signer = persistedUser(SIGNER_CODE);
    thirdPillarTransaction(
        SIGNER_CODE,
        "Märkimine",
        OWN_CONTRIBUTION_SOURCE,
        " " + SIGNER_CODE + " ",
        OTHER_IBAN,
        SIGNING_DAY.minusDays(60));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(null, lastMicrosecondInTallinn(SIGNING_DAY.minusDays(60)), true));
  }

  @Test
  void aThirdPillarTransactionOnOrAfterTheSigningDayIsNoSightingBeforeIt() {
    var signer = persistedUser(SIGNER_CODE);
    thirdPillarContribution(SIGNER_CODE, OTHER_IBAN, SIGNING_DAY);
    thirdPillarContribution(SIGNER_CODE, OTHER_IBAN, SIGNING_DAY.plusDays(1));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN))).isEqualTo(measured(null, null, false));
  }

  @Test
  void theSigningDayThirdPillarTransactionsMustPrecedeIsTheDayInTallinn() {
    var signer = persistedUser(SIGNER_CODE);
    thirdPillarContribution(SIGNER_CODE, OTHER_IBAN, LocalDate.parse("2026-11-19"));
    thirdPillarContribution(SIGNER_CODE, PAYOUT_IBAN, LocalDate.parse("2026-11-20"));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN, Instant.parse("2026-11-19T23:30:00Z"))))
        .isEqualTo(measured(null, Instant.parse("2026-11-19T21:59:59.999999Z"), true));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "   ", "\t", "N/A", "EE111111111111111111"})
  void aThirdPillarTransactionWithoutAValidCounterpartyAccountIsNoSighting(
      @Nullable String counterpartyIban) {
    var signer = persistedUser(SIGNER_CODE);
    thirdPillarContribution(SIGNER_CODE, counterpartyIban, SIGNING_DAY.minusDays(60));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN))).isEqualTo(measured(null, null, false));
  }

  @ParameterizedTest
  @ValueSource(strings = {"09:00", "14:00"})
  void anotherIbanSeenInTheThirdPillarOnTheDayThePayoutIbanWasFirstSeenIsNotSeenBeforeIt(
      String tallinnTime) {
    var signer = persistedUser(SIGNER_CODE);
    var payoutIbanSeenAt = atInTallinn(SAME_DAY, tallinnTime);
    ownDeposit(SIGNER_CODE, PAYOUT_IBAN, payoutIbanSeenAt);
    thirdPillarContribution(SIGNER_CODE, OTHER_IBAN, SAME_DAY);

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(payoutIbanSeenAt, lastMicrosecondInTallinn(SAME_DAY), false));
  }

  @ParameterizedTest
  @ValueSource(strings = {"09:00", "14:00"})
  void aPayoutIbanSeenInTheThirdPillarCountsAsSeenFromTheStartOfThatDay(String tallinnTime) {
    var signer = persistedUser(SIGNER_CODE);
    var otherIbanSeenAt = atInTallinn(SAME_DAY, tallinnTime);
    thirdPillarContribution(SIGNER_CODE, PAYOUT_IBAN, SAME_DAY);
    ownDeposit(SIGNER_CODE, OTHER_IBAN, otherIbanSeenAt);

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(startInTallinn(SAME_DAY), otherIbanSeenAt, false));
  }

  @Test
  void anotherIbanSeenInTheThirdPillarTheDayBeforeThePayoutIbanIsSeenBeforeIt() {
    var signer = persistedUser(SIGNER_CODE);
    thirdPillarContribution(SIGNER_CODE, OTHER_IBAN, SAME_DAY);
    thirdPillarContribution(SIGNER_CODE, PAYOUT_IBAN, SAME_DAY.plusDays(1));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(
            measured(
                startInTallinn(SAME_DAY.plusDays(1)), lastMicrosecondInTallinn(SAME_DAY), true));
  }

  @Test
  void anotherIbansExactSightingIsNotWeakenedByItsThirdPillarRowOnTheSameDay() {
    var signer = persistedUser(SIGNER_CODE);
    var otherIbanSeenAt = atInTallinn(SAME_DAY, "09:00");
    var payoutIbanSeenAt = atInTallinn(SAME_DAY, "14:00");
    ownDeposit(SIGNER_CODE, OTHER_IBAN, otherIbanSeenAt);
    thirdPillarContribution(SIGNER_CODE, OTHER_IBAN, SAME_DAY);
    ownDeposit(SIGNER_CODE, PAYOUT_IBAN, payoutIbanSeenAt);

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(payoutIbanSeenAt, otherIbanSeenAt, true));
  }

  @Test
  void aPayoutIbansThirdPillarRowMakesItSeenFromTheStartOfItsDayDespiteALaterExactSighting() {
    var signer = persistedUser(SIGNER_CODE);
    var otherIbanSeenAt = atInTallinn(SAME_DAY.plusDays(1), "12:00");
    thirdPillarContribution(SIGNER_CODE, PAYOUT_IBAN, SAME_DAY);
    ownDeposit(SIGNER_CODE, OTHER_IBAN, otherIbanSeenAt);
    ownDeposit(SIGNER_CODE, PAYOUT_IBAN, atInTallinn(SAME_DAY.plusDays(2), "12:00"));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(startInTallinn(SAME_DAY), otherIbanSeenAt, false));
  }

  @ParameterizedTest
  @CsvSource({"29, true", "30, false"})
  void aPayoutIbanSeenOnlyInTheThirdPillarIsNewForThirtyDaysCountedFromTheStartOfItsDay(
      int daysBeforeSigning, boolean isNew) {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, OTHER_IBAN, A_YEAR_BEFORE);
    thirdPillarContribution(SIGNER_CODE, PAYOUT_IBAN, SIGNING_DAY.minusDays(daysBeforeSigning));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)).fires()).isEqualTo(isNew);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "   "})
  void anAcceptedPayoutMandateWithoutAnIbanIsNoSighting(@Nullable String iban) {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, iban, A_YEAR_BEFORE);

    assertThat(check.measure(signing(signer, PAYOUT_IBAN))).isEqualTo(measured(null, null, false));
  }

  @Test
  void anAcceptedFundPensionOpeningIsASightingOfItsIban() {
    var signer = persistedUser(SIGNER_CODE);
    var opening =
        new FundPensionOpeningMandateDetails(
            THIRD, new FundPensionDuration(20, true), new BankAccountDetails(ESTONIAN, OTHER_IBAN));
    process(payoutMandate(signer, opening, A_YEAR_BEFORE), true, A_YEAR_BEFORE);

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(null, A_YEAR_BEFORE, true));
  }

  @Test
  void aPayoutIbanOfSomeoneWithNoOtherIbanSeenIsNotNew() {
    var signer = persistedUser(SIGNER_CODE);

    assertThat(check.measure(signing(signer, PAYOUT_IBAN))).isEqualTo(measured(null, null, false));
  }

  @Test
  void thePersonsOnlyIbanIsNotNew() {
    var signer = persistedUser(SIGNER_CODE);
    ownDeposit(SIGNER_CODE, PAYOUT_IBAN, SIGNED_AT.minus(5, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(SIGNED_AT.minus(5, DAYS), null, false));
  }

  @Test
  void aPayoutIbanSeenBeforeAnyOtherIsNotNew() {
    var signer = persistedUser(SIGNER_CODE);
    redemption(signer, SIGNER_CODE, PAYOUT_IBAN, PROCESSED, SIGNED_AT.minus(20, DAYS));
    ownDeposit(SIGNER_CODE, OTHER_IBAN, SIGNED_AT.minus(10, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(SIGNED_AT.minus(20, DAYS), SIGNED_AT.minus(10, DAYS), false));
  }

  @Test
  void aPayoutIbanIsAsOldAsItsFirstSightingInAnySource() {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, OTHER_IBAN, A_YEAR_BEFORE);
    ownDeposit(SIGNER_CODE, PAYOUT_IBAN, SIGNED_AT.minus(60, DAYS));
    acceptedPayout(signer, PAYOUT_IBAN, SIGNED_AT.minus(2, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(SIGNED_AT.minus(60, DAYS), A_YEAR_BEFORE, false));
  }

  @Test
  void anEarlierSightingOfTheSameIbanSpelledDifferentlyMakesItNotNew() {
    var signer = persistedUser(SIGNER_CODE);
    ownDeposit(SIGNER_CODE, OTHER_IBAN, A_YEAR_BEFORE);
    redemption(
        signer, SIGNER_CODE, "ee47 1000 0010 2014 5685", PROCESSED, SIGNED_AT.minus(60, DAYS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)).fires()).isFalse();
  }

  @Test
  void aPayoutSentToEpisAtOrAfterSigningIsNoSightingBeforeIt() {
    var signer = persistedUser(SIGNER_CODE);
    ownDeposit(SIGNER_CODE, OTHER_IBAN, A_YEAR_BEFORE);
    acceptedPayout(signer, PAYOUT_IBAN, SIGNED_AT);
    acceptedPayout(signer, PAYOUT_IBAN, SIGNED_AT.plusMillis(300));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN)))
        .isEqualTo(measured(null, A_YEAR_BEFORE, true));
  }

  @Test
  void recordsCreatedAfterSigningAreNoSightingsBeforeIt() {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, OTHER_IBAN, SIGNED_AT.plus(1, HOURS));
    ownDeposit(SIGNER_CODE, OTHER_IBAN, SIGNED_AT.plus(1, HOURS));
    redemption(signer, SIGNER_CODE, OTHER_IBAN, PROCESSED, SIGNED_AT.plus(1, HOURS));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN))).isEqualTo(measured(null, null, false));
  }

  @Test
  void anotherPersonsPayoutsDepositsAndRedemptionsAreNotTheSignersSightings() {
    var signer = persistedUser(SIGNER_CODE);
    var otherPerson = persistedUser(OTHER_PERSON_CODE);
    acceptedPayout(otherPerson, OTHER_IBAN, A_YEAR_BEFORE);
    ownDeposit(OTHER_PERSON_CODE, OTHER_IBAN, A_YEAR_BEFORE);
    redemption(signer, OTHER_PERSON_CODE, OTHER_IBAN, PROCESSED, A_YEAR_BEFORE);
    thirdPillarContribution(OTHER_PERSON_CODE, OTHER_IBAN, SIGNING_DAY.minusDays(60));

    assertThat(check.measure(signing(signer, PAYOUT_IBAN))).isEqualTo(measured(null, null, false));
  }

  @Test
  void aDepositIntoTheSignersSavingsFundFromSomeoneElseIsNotTheSignersIban() {
    var signer = persistedUser(SIGNER_CODE);
    deposit(SIGNER_CODE, OTHER_IBAN, OTHER_PERSON_CODE, A_YEAR_BEFORE);

    assertThat(check.measure(signing(signer, PAYOUT_IBAN))).isEqualTo(measured(null, null, false));
  }

  @Test
  void eachPayoutMandateOfTheBatchGetsItsOwnSightingAndOneNewIbanFiresTheSignal() {
    var signer = persistedUser(SIGNER_CODE);
    acceptedPayout(signer, OTHER_IBAN, A_YEAR_BEFORE);
    var batch =
        aSignedPayoutBatch()
            .userId(signer.getIdOrThrow())
            .personalCode(SIGNER_CODE)
            .payoutIbanByMandateId(
                Map.of(OTHER_PAYOUT_MANDATE_ID, OTHER_IBAN, PAYOUT_MANDATE_ID, PAYOUT_IBAN))
            .build();

    assertThat(check.measure(batch))
        .isEqualTo(
            new NewIbanMeasurement(
                Map.of(
                    OTHER_PAYOUT_MANDATE_ID,
                    new PayoutIbanSighting(A_YEAR_BEFORE, null),
                    PAYOUT_MANDATE_ID,
                    new PayoutIbanSighting(null, A_YEAR_BEFORE)),
                true));
  }

  @Test
  void theSightingsAreRecordedByMandate() {
    var row = MandateBatchTakeoverCheck.builder();
    var sightings =
        Map.of(PAYOUT_MANDATE_ID, new PayoutIbanSighting(SIGNED_AT.minus(3, DAYS), A_YEAR_BEFORE));

    new NewIbanMeasurement(sightings, true).recordIn(row);

    assertThat(row.build())
        .usingRecursiveComparison()
        .isEqualTo(MandateBatchTakeoverCheck.builder().payoutIbanSightings(sightings).build());
  }

  private static NewIbanMeasurement measured(
      @Nullable Instant payoutIbanFirstSeenAt,
      @Nullable Instant otherIbanFirstSeenAt,
      boolean fires) {
    return new NewIbanMeasurement(
        Map.of(
            PAYOUT_MANDATE_ID, new PayoutIbanSighting(payoutIbanFirstSeenAt, otherIbanFirstSeenAt)),
        fires);
  }

  private static SignedPayoutBatch signing(User signer, String payoutIban) {
    return signing(signer, payoutIban, SIGNED_AT);
  }

  private static SignedPayoutBatch signing(User signer, String payoutIban, Instant signedAt) {
    return aSignedPayoutBatch()
        .userId(signer.getIdOrThrow())
        .personalCode(signer.getPersonalCode())
        .signedAt(signedAt)
        .payoutIbanByMandateId(Map.of(PAYOUT_MANDATE_ID, payoutIban))
        .build();
  }

  private static Instant startInTallinn(LocalDate day) {
    return day.atStartOfDay(TALLINN).toInstant();
  }

  private static Instant lastMicrosecondInTallinn(LocalDate day) {
    return startInTallinn(day.plusDays(1)).minus(1, MICROS);
  }

  private static Instant atInTallinn(LocalDate day, String time) {
    return day.atTime(LocalTime.parse(time)).atZone(TALLINN).toInstant();
  }

  private static PartialWithdrawalMandateDetails withdrawalTo(@Nullable String iban) {
    return new PartialWithdrawalMandateDetails(
        THIRD,
        new BankAccountDetails(ESTONIAN, iban),
        List.of(new FundWithdrawalAmount("EE3600001707", 10, BigDecimal.TEN)),
        "EST");
  }

  private User persistedUser(String personalCode) {
    return entityManager.persistAndFlush(
        User.builder().firstName("Test").lastName("Person").personalCode(personalCode).build());
  }

  private void acceptedPayout(User user, @Nullable String iban, Instant sentAt) {
    process(payoutMandate(user, withdrawalTo(iban), sentAt), true, sentAt);
  }

  private Mandate payoutMandate(User user, MandateDetails details, Instant createdAt) {
    var batch =
        entityManager.persist(
            MandateBatch.builder().status(SIGNED).mandates(new ArrayList<>()).build());
    var mandate =
        Mandate.builder()
            .user(user)
            .pillar(details.pillar().toInt())
            .details(details)
            .address(Country.builder().countryCode("EE").build())
            .metadata(Map.of())
            .fundTransferExchanges(List.of())
            .build();
    mandate.setMandateBatch(batch);
    entityManager.persist(mandate);
    mandate.setCreatedDate(createdAt);
    entityManager.flush();
    return mandate;
  }

  private void process(Mandate mandate, @Nullable Boolean successful, Instant sentAt) {
    jdbcClient
        .sql(
            """
            INSERT INTO mandate_process (mandate_id, process_id, type, successful, created_date)
            VALUES (:mandateId, :processId, 'PARTIAL_WITHDRAWAL', :successful, :createdDate)
            """)
        .param("mandateId", mandate.getIdOrThrow())
        .param("processId", UUID.randomUUID().toString())
        .param("successful", successful)
        .param("createdDate", Timestamp.from(sentAt))
        .update();
  }

  private void thirdPillarContribution(
      String personalCode, @Nullable String counterpartyIban, LocalDate reportingDate) {
    thirdPillarTransaction(
        personalCode,
        "Märkimine",
        OWN_CONTRIBUTION_SOURCE,
        personalCode,
        counterpartyIban,
        reportingDate);
  }

  private void thirdPillarTransaction(
      String personalCode,
      String type,
      String source,
      String counterpartyCode,
      @Nullable String counterpartyIban,
      LocalDate reportingDate) {
    jdbcClient
        .sql(
            """
            INSERT INTO analytics.third_pillar_transactions
              (reporting_date, full_name, personal_id, account_no, transaction_type,
               transaction_source, share_amount, share_price, nav, transaction_value,
               counterparty_name, counterparty_code, counterparty_bank_account)
            VALUES
              (:reportingDate, 'Test Person', :personalCode, 'EE123', :type,
               :source, 10, 1, 1, 10, 'Test Payer', :counterpartyCode, :counterpartyIban)
            """)
        .param("reportingDate", reportingDate)
        .param("personalCode", personalCode)
        .param("type", type)
        .param("source", source)
        .param("counterpartyCode", counterpartyCode)
        .param("counterpartyIban", counterpartyIban)
        .update();
  }

  private void ownDeposit(String personalCode, String remitterIban, Instant recordedAt) {
    deposit(personalCode, remitterIban, personalCode, recordedAt);
  }

  private void deposit(
      String personalCode, String remitterIban, String remitterIdCode, Instant recordedAt) {
    jdbcClient
        .sql(
            """
            INSERT INTO saving_fund_payment
              (id, amount, currency, remitter_iban, remitter_id_code, remitter_name,
               party_type, party_code, status, created_at)
            VALUES
              (:id, 100.00, 'EUR', :remitterIban, :remitterIdCode, 'Test Remitter',
               'PERSON', :partyCode, 'PROCESSED', :createdAt)
            """)
        .param("id", UUID.randomUUID())
        .param("remitterIban", remitterIban)
        .param("remitterIdCode", remitterIdCode)
        .param("partyCode", personalCode)
        .param("createdAt", Timestamp.from(recordedAt))
        .update();
  }

  private void redemption(
      User requester,
      String partyCode,
      String customerIban,
      RedemptionRequest.Status status,
      Instant paidOutAt) {
    redemption(requester, partyCode, customerIban, status, paidOutAt.minus(1, DAYS), paidOutAt);
  }

  private void redemption(
      User requester,
      String partyCode,
      String customerIban,
      RedemptionRequest.Status status,
      Instant requestedAt,
      @Nullable Instant paidOutAt) {
    jdbcClient
        .sql(
            """
            INSERT INTO redemption_request
              (id, user_id, party_type, party_code, fund_units, requested_amount,
               customer_iban, status, requested_at, processed_at, updated_at)
            VALUES
              (:id, :userId, 'PERSON', :partyCode, 10.00000, 10.00,
               :customerIban, :status, :requestedAt, :processedAt, :updatedAt)
            """)
        .param("id", UUID.randomUUID())
        .param("userId", requester.getIdOrThrow())
        .param("partyCode", partyCode)
        .param("customerIban", customerIban)
        .param("status", status.name())
        .param("requestedAt", Timestamp.from(requestedAt))
        .param("processedAt", paidOutAt == null ? null : Timestamp.from(paidOutAt))
        .param("updatedAt", Timestamp.from(paidOutAt == null ? requestedAt : paidOutAt))
        .update();
  }
}
