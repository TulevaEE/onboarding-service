package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.FUND_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.INSTRUMENT_WITHOUT_TRADING_TYPE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.MODEL_WEIGHT_ABOVE_HARD_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.MODEL_WEIGHT_ON_AN_INACTIVE_INSTRUMENT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.MODEL_WEIGHT_WITHOUT_A_STORED_HARD_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.NEGATIVE_FUND_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.NEGATIVE_MODEL_WEIGHT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.NEGATIVE_POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.WEIGHT_PERCENT_ABOVE_HARD_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.APPLICABLE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.INVALID;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.INFO;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.WARNING;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.then;

import ee.tuleva.onboarding.admin.StatedMachine;
import ee.tuleva.onboarding.investment.config.InstrumentTradingExceptions;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository;
import ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import({
  OfficialValuesCheckService.class,
  OfficialValuesChecker.class,
  OfficialValuesCheckNotifier.class,
  PositionLimitValues.class,
  FundLimitValues.class,
  ModelPortfolioValues.class,
  HardLimitGate.class,
  HardLimitsInForce.class,
  InstrumentTradingSettings.class,
  InstrumentTradingExceptions.class,
  OfficialValuesApplier.class,
  OfficialValuesApplyService.class,
  PositionLimitWriter.class,
  FundLimitWriter.class,
  ModelPortfolioWriter.class,
  OfficialValuesApplyIT.FixedClock.class
})
class OfficialValuesApplyIT {

  private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
  private static final LocalDate IN_FORCE_SINCE = LocalDate.of(2026, 1, 1);
  private static final LocalDate PAST_VERSION = LocalDate.of(2026, 12, 1);
  private static final LocalDate FUTURE_VERSION = LocalDate.of(2027, 1, 1);
  private static final String FIRST = "XS0000000013";
  private static final String SECOND = "XS0000000021";
  private static final String THIRD = "XS0000000039";
  private static final String PR = "https://example.org/pull/1";
  private static final StatedMachine WORKFLOW =
      new StatedMachine("officialvaluestest", "https://example.org/runs/1", "jti-1");

  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, ZoneId.of("Europe/Tallinn"));
    }
  }

  @Autowired OfficialValuesCheckService checkService;
  @Autowired OfficialValuesApplyService applyService;
  @Autowired PositionLimitRepository positionLimits;
  @Autowired FundLimitRepository fundLimits;
  @Autowired ModelPortfolioAllocationRepository allocations;
  @Autowired JdbcClient jdbcClient;
  @Autowired EntityManager entityManager;

  @MockitoBean OperationsNotificationService notifications;

  @BeforeEach
  void instrumentsAreKnown() {
    List.of(FIRST, SECOND, THIRD).forEach(this::inTheInstrumentReference);
  }

  @Test
  void anApplicableLimitVersionDatedInThePastIsStoredUnderTheInstrumentsNameAndLinkedToItsCheck() {
    var check =
        checkService.check(
            document(
                POSITION_LIMIT,
                PAST_VERSION,
                positionRow(TUK75, FIRST, PAST_VERSION, "18", "20"),
                positionRow(TUK75, SECOND, PAST_VERSION, "9", "10")),
            WORKFLOW);

    applyService.applyDue();

    assertThat(positionLimits.findByFundAndEffectiveDate(TUK75, PAST_VERSION))
        .extracting(
            PositionLimit::getIsin,
            PositionLimit::getLabel,
            limit -> limit.getSoftLimitPercent().stripTrailingZeros().toPlainString(),
            limit -> limit.getHardLimitPercent().stripTrailingZeros().toPlainString(),
            PositionLimit::getOfficialValuesCheckId)
        .containsExactlyInAnyOrder(
            tuple(FIRST, nameOf(FIRST), "18", "20", check.id()),
            tuple(SECOND, nameOf(SECOND), "9", "10", check.id()));
    assertThat(applications()).containsExactly(new StoredApplication(check.id(), "APPLIED", 2, 0));
    then(notifications)
        .should()
        .sendMessage(
            """
            Official values applied: knowledge/example.md POSITION_LIMIT version 01.12.2026, effective 2026-12-01
            Rows: 2 added, 0 already stored and linked
            Action: none (check %d, %s)"""
                .formatted(check.id(), PR),
            INVESTMENT,
            INFO);
  }

  @Test
  void aRowAlreadyStoredWithTheSameValuesOnTheVersionDateIsLinkedInsteadOfStoredTwice() {
    givenPositionLimit(TUK75, FIRST, PAST_VERSION, "18", "20");
    var check =
        checkService.check(
            document(
                POSITION_LIMIT,
                PAST_VERSION,
                positionRow(TUK75, FIRST, PAST_VERSION, "18.00", "20"),
                positionRow(TUK75, SECOND, PAST_VERSION, "9", "10")),
            WORKFLOW);

    applyService.applyDue();

    assertThat(positionLimits.findByFundAndEffectiveDate(TUK75, PAST_VERSION))
        .extracting(PositionLimit::getIsin, PositionLimit::getOfficialValuesCheckId)
        .containsExactlyInAnyOrder(tuple(FIRST, check.id()), tuple(SECOND, check.id()));
    assertThat(applications()).containsExactly(new StoredApplication(check.id(), "APPLIED", 1, 1));
  }

  @Test
  void aDifferentValueStoredForTheVersionDateAfterTheCheckRefusesTheWholeVersionAndWritesNothing() {
    var check =
        checkService.check(
            document(
                POSITION_LIMIT,
                PAST_VERSION,
                positionRow(TUK75, FIRST, PAST_VERSION, "18", "20"),
                positionRow(TUK75, SECOND, PAST_VERSION, "9", "10")),
            WORKFLOW);
    givenPositionLimit(TUK75, FIRST, PAST_VERSION, "17", "20");

    applyService.applyDue();

    assertThat(positionLimits.findByFundAndEffectiveDate(TUK75, PAST_VERSION))
        .extracting(PositionLimit::getIsin, PositionLimit::getOfficialValuesCheckId)
        .containsExactly(tuple(FIRST, null));
    assertThat(applications()).containsExactly(new StoredApplication(check.id(), "REFUSED", 0, 0));
    then(notifications)
        .should()
        .sendMessage(
            """
            Official values NOT applied: knowledge/example.md POSITION_LIMIT version 01.12.2026, effective 2026-12-01
            Cause: DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE TUK75 %s
            Action: fix the stored row or the document, then re-run the official values workflow (check %d, %s)"""
                .formatted(FIRST, check.id(), PR),
            INVESTMENT,
            WARNING);
  }

  @Test
  void aRowStoredOnTheVersionDateForAnInstrumentTheDocumentDoesNotNameRefusesTheVersion() {
    var check =
        checkService.check(
            document(
                POSITION_LIMIT, PAST_VERSION, positionRow(TUK75, FIRST, PAST_VERSION, "18", "20")),
            WORKFLOW);
    givenPositionLimit(TUK75, THIRD, PAST_VERSION, "5", "6");

    applyService.applyDue();

    assertThat(applications()).containsExactly(new StoredApplication(check.id(), "REFUSED", 0, 0));
    assertThat(positionLimits.findByFundAndEffectiveDate(TUK75, PAST_VERSION))
        .extracting(PositionLimit::getIsin)
        .containsExactly(THIRD);
  }

  @Test
  void onlyTheLatestApplicableCheckOfAVersionIsAppliedAndTheEarlierOneIsSuperseded() {
    var earlier =
        checkService.check(
            document(
                POSITION_LIMIT, PAST_VERSION, positionRow(TUK75, FIRST, PAST_VERSION, "17", "20")),
            WORKFLOW);
    var later =
        checkService.check(
            document(
                POSITION_LIMIT, PAST_VERSION, positionRow(TUK75, FIRST, PAST_VERSION, "18", "20")),
            WORKFLOW);

    applyService.applyDue();

    assertThat(applications())
        .containsExactly(
            new StoredApplication(earlier.id(), "SUPERSEDED", 0, 0),
            new StoredApplication(later.id(), "APPLIED", 1, 0));
    assertThat(positionLimits.findByFundAndEffectiveDate(TUK75, PAST_VERSION))
        .extracting(limit -> limit.getSoftLimitPercent().stripTrailingZeros().toPlainString())
        .containsExactly("18");
  }

  @Test
  void anInvalidRerunOfAVersionDoesNotSupersedeItsApplicableCheck() {
    var applicable =
        checkService.check(
            document(
                POSITION_LIMIT, PAST_VERSION, positionRow(TUK75, FIRST, PAST_VERSION, "17", "20")),
            WORKFLOW);
    var invalidRerun =
        checkService.check(
            document(
                POSITION_LIMIT, PAST_VERSION, positionRow(TUK75, FIRST, PAST_VERSION, "20", "20")),
            WORKFLOW);

    applyService.applyDue();

    assertThat(invalidRerun.verdict()).isEqualTo(INVALID);
    assertThat(applications())
        .containsExactly(new StoredApplication(applicable.id(), "APPLIED", 1, 0));
    assertThat(positionLimits.findByFundAndEffectiveDate(TUK75, PAST_VERSION))
        .extracting(limit -> limit.getSoftLimitPercent().stripTrailingZeros().toPlainString())
        .containsExactly("17");
  }

  @Test
  void aVersionNotYetInForceWaitsAndADecidedCheckIsNotDecidedAgain() {
    checkService.check(
        document(
            POSITION_LIMIT, FUTURE_VERSION, positionRow(TUK75, FIRST, FUTURE_VERSION, "18", "20")),
        WORKFLOW);
    var due =
        checkService.check(
            document(
                POSITION_LIMIT, PAST_VERSION, positionRow(TUK00, FIRST, PAST_VERSION, "18", "20")),
            WORKFLOW);

    applyService.applyDue();
    applyService.applyDue();

    assertThat(applications()).containsExactly(new StoredApplication(due.id(), "APPLIED", 1, 0));
    assertThat(positionLimits.findByFundAndEffectiveDate(TUK75, FUTURE_VERSION)).isEmpty();
  }

  @Test
  void aFundLimitVersionIsStoredLinkedToItsCheckAndKeepsTheMaxFreeCashTheDocumentDoesNotState() {
    fundLimits.save(
        FundLimit.builder()
            .fund(TUK00)
            .effectiveDate(IN_FORCE_SINCE)
            .reserveSoft(new BigDecimal("200000"))
            .reserveHard(new BigDecimal("100000"))
            .minTransaction(new BigDecimal("50000"))
            .maxFreeCash(new BigDecimal("900000"))
            .build());
    var check =
        checkService.check(
            document(FUND_LIMIT, PAST_VERSION, fundRow(TUK00, PAST_VERSION, "40000")), WORKFLOW);

    applyService.applyDue();

    assertThat(fundLimits.findByFundAndEffectiveDate(TUK00, PAST_VERSION))
        .get()
        .extracting(
            limit -> limit.getMinTransaction().stripTrailingZeros().toPlainString(),
            limit -> limit.getMaxFreeCash().stripTrailingZeros().toPlainString(),
            FundLimit::getOfficialValuesCheckId)
        .containsExactly("40000", "900000", check.id());
    assertThat(applications()).containsExactly(new StoredApplication(check.id(), "APPLIED", 1, 0));
  }

  @Test
  void theModelIsStoredAsOneWholeVersionWithItsZeroWeightsAndWithoutAnyTradingSettingsOrProvider() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "60", "65");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    var check =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "60.00"),
                modelRow(TUK75, SECOND, PAST_VERSION, "40.00"),
                modelRow(TUK75, THIRD, PAST_VERSION, "0")),
            WORKFLOW);

    applyService.applyDue();

    assertThat(allocations.findByFundAndEffectiveDate(TUK75, PAST_VERSION))
        .extracting(
            ModelPortfolioAllocation::getIsin,
            allocation -> allocation.getWeight().stripTrailingZeros().toPlainString(),
            ModelPortfolioAllocation::getOfficialValuesCheckId,
            ModelPortfolioAllocation::getProvider,
            ModelPortfolioAllocation::getInstrumentType,
            ModelPortfolioAllocation::getOrderVenue,
            ModelPortfolioAllocation::isFastSell,
            ModelPortfolioAllocation::getLabel)
        .containsExactlyInAnyOrder(
            tuple(FIRST, "0.6", check.id(), null, null, null, false, null),
            tuple(SECOND, "0.4", check.id(), null, null, null, false, null),
            tuple(THIRD, "0", check.id(), null, null, null, false, null));
    assertThat(applications()).containsExactly(new StoredApplication(check.id(), "APPLIED", 3, 0));
  }

  @Test
  void theLimitsOfLisa2AreAppliedBeforeTheModelOfLisa1EvenWhenLisa1WasCheckedFirst() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "45", "50");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    var model =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "50"),
                modelRow(TUK75, SECOND, PAST_VERSION, "50")),
            WORKFLOW);
    var limits =
        checkService.check(
            document(
                POSITION_LIMIT,
                PAST_VERSION,
                positionRow(TUK75, FIRST, PAST_VERSION, "55", "60"),
                positionRow(TUK75, SECOND, PAST_VERSION, "45", "50")),
            WORKFLOW);

    applyService.applyDue();

    assertThat(applications())
        .containsExactly(
            new StoredApplication(limits.id(), "APPLIED", 2, 0),
            new StoredApplication(model.id(), "APPLIED", 2, 0));
  }

  @Test
  void aModelVersionInForceThatBreaksAHardLimitIsInvalidAndNeverApplied() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "45", "50");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");

    var check =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55"),
                modelRow(TUK75, SECOND, PAST_VERSION, "45")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(INVALID);
    assertThat(check.reasons())
        .containsExactly(
            new Reason(
                MODEL_WEIGHT_ABOVE_HARD_LIMIT,
                TUK75,
                FIRST,
                "weightPercent=55, hardLimitPercent=50"));
    assertThat(applications()).isEmpty();
    assertThat(allocations.findByFundAndEffectiveDate(TUK75, PAST_VERSION)).isEmpty();
  }

  @Test
  void aHardLimitLoweredAfterTheCheckRefusesTheModelVersionAtApplyTime() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "55", "60");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    var check =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55"),
                modelRow(TUK75, SECOND, PAST_VERSION, "45")),
            WORKFLOW);
    givenPositionLimit(TUK75, FIRST, PAST_VERSION, "45", "50");
    givenPositionLimit(TUK75, SECOND, PAST_VERSION, "45", "50");

    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(APPLICABLE);
    assertThat(applications()).containsExactly(new StoredApplication(check.id(), "REFUSED", 0, 0));
    assertThat(allocations.findByFundAndEffectiveDate(TUK75, PAST_VERSION)).isEmpty();
  }

  @Test
  void aModelVersionStillInForceIsMeasuredAgainstTheHardLimitsInForceTodayNotOnItsOwnDate() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "55", "60");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    givenPositionLimit(TUK75, FIRST, PAST_VERSION, "45", "50");
    givenPositionLimit(TUK75, SECOND, PAST_VERSION, "45", "50");
    var modelDate = LocalDate.of(2026, 6, 1);

    var check =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                modelDate,
                modelRow(TUK75, FIRST, modelDate, "55"),
                modelRow(TUK75, SECOND, modelDate, "45")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(INVALID);
    assertThat(check.reasons())
        .containsExactly(
            new Reason(
                MODEL_WEIGHT_ABOVE_HARD_LIMIT,
                TUK75,
                FIRST,
                "weightPercent=55, hardLimitPercent=50"));
    assertThat(allocations.findByFundAndEffectiveDate(TUK75, modelDate)).isEmpty();
  }

  @Test
  void aModelStoredOnTheVersionDateThatDiffersOnlyWithinTheDocumentsRoundingIsRefusedNotLinked() {
    givenAllocation(TUK75, FIRST, PAST_VERSION, "0.5549");
    givenAllocation(TUK75, SECOND, PAST_VERSION, "0.4451");

    var check =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55.5"),
                modelRow(TUK75, SECOND, PAST_VERSION, "44.5")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(INVALID);
    assertThat(check.reasons())
        .containsExactly(new Reason(DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE, TUK75, null));
    assertThat(applications()).isEmpty();
    assertThat(allocations.findByFundAndEffectiveDate(TUK75, PAST_VERSION))
        .allSatisfy(stored -> assertThat(stored.getOfficialValuesCheckId()).isNull());
  }

  @Test
  void aModelStoredOnTheVersionDateWithExactlyTheDocumentsWeightsIsLinked() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "55", "60");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    givenAllocation(TUK75, FIRST, PAST_VERSION, "0.555");
    givenAllocation(TUK75, SECOND, PAST_VERSION, "0.445");

    var check =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55.5"),
                modelRow(TUK75, SECOND, PAST_VERSION, "44.5")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(APPLICABLE);
    assertThat(applications()).containsExactly(new StoredApplication(check.id(), "APPLIED", 0, 2));
  }

  @Test
  void aLimitVersionRefusedOverAConflictingStoredRowStillHoldsTheModelToItsStricterHardLimit() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "55", "60");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    var model =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55"),
                modelRow(TUK75, SECOND, PAST_VERSION, "45")),
            WORKFLOW);
    var limits =
        checkService.check(
            document(
                POSITION_LIMIT,
                PAST_VERSION,
                positionRow(TUK75, FIRST, PAST_VERSION, "45", "50"),
                positionRow(TUK75, SECOND, PAST_VERSION, "45", "50")),
            WORKFLOW);
    givenPositionLimit(TUK75, FIRST, PAST_VERSION, "55", "60");

    applyService.applyDue();
    applyService.applyDue();

    assertThat(model.verdict()).isEqualTo(APPLICABLE);
    assertThat(applications())
        .containsExactly(
            new StoredApplication(limits.id(), "REFUSED", 0, 0),
            new StoredApplication(model.id(), "REFUSED", 0, 0));
    assertThat(allocations.findByFundAndEffectiveDate(TUK75, PAST_VERSION)).isEmpty();
  }

  @Test
  void aRefusedLimitVersionStillBindsAModelCheckedAfterAnUnchangedRecheckCameBackInvalid() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "55", "60");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    var adoptedLimits =
        document(
            POSITION_LIMIT,
            PAST_VERSION,
            positionRow(TUK75, FIRST, PAST_VERSION, "45", "50"),
            positionRow(TUK75, SECOND, PAST_VERSION, "45", "50"));
    var refused = checkService.check(adoptedLimits, WORKFLOW);
    givenPositionLimit(TUK75, FIRST, PAST_VERSION, "55", "60");
    applyService.applyDue();
    var recheck = checkService.check(adoptedLimits, WORKFLOW);

    var model =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55"),
                modelRow(TUK75, SECOND, PAST_VERSION, "45")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(recheck.verdict()).isEqualTo(INVALID);
    assertThat(model.verdict()).isEqualTo(INVALID);
    assertThat(model.reasons())
        .containsExactly(
            new Reason(
                MODEL_WEIGHT_ABOVE_HARD_LIMIT,
                TUK75,
                FIRST,
                "weightPercent=55, hardLimitPercent=50"));
    assertThat(applications())
        .containsExactly(new StoredApplication(refused.id(), "REFUSED", 0, 0));
    assertThat(allocations.findByFundAndEffectiveDate(TUK75, PAST_VERSION)).isEmpty();
  }

  @Test
  void aLimitVersionCheckedAgainAfterARefusalHoldsTheModelToItsLatestValuesOnly() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "45", "50");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    checkService.check(
        document(
            POSITION_LIMIT,
            PAST_VERSION,
            positionRow(TUK75, FIRST, PAST_VERSION, "45", "50"),
            positionRow(TUK75, SECOND, PAST_VERSION, "45", "50")),
        WORKFLOW);
    checkService.check(
        document(
            POSITION_LIMIT,
            PAST_VERSION,
            positionRow(TUK75, FIRST, PAST_VERSION, "55", "60"),
            positionRow(TUK75, SECOND, PAST_VERSION, "45", "50")),
        WORKFLOW);

    var model =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55"),
                modelRow(TUK75, SECOND, PAST_VERSION, "45")),
            WORKFLOW);

    assertThat(model.verdict()).isEqualTo(APPLICABLE);
  }

  @Test
  void aModelVersionWithANegativeWeightIsInvalidAndTheModelInForceStays() {
    givenAllocation(TUK75, FIRST, IN_FORCE_SINCE, "0.5");
    givenAllocation(TUK75, SECOND, IN_FORCE_SINCE, "0.5");

    var check =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "-10"),
                modelRow(TUK75, SECOND, PAST_VERSION, "55"),
                modelRow(TUK75, THIRD, PAST_VERSION, "55")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(INVALID);
    assertThat(check.reasons())
        .containsExactly(new Reason(NEGATIVE_MODEL_WEIGHT, TUK75, FIRST, "-10"));
    assertThat(applications()).isEmpty();
    assertThat(allocations.findLatestByFundAsOf(TUK75, PAST_VERSION))
        .extracting(ModelPortfolioAllocation::getEffectiveDate)
        .containsOnly(IN_FORCE_SINCE);
  }

  @Test
  void aModelNamingAnInstrumentWithoutAnEtfOrFundTypeIsInvalidEvenAtZeroWeight() {
    givenAllocation(TUK75, FIRST, IN_FORCE_SINCE, "0.5");
    givenAllocation(TUK75, SECOND, IN_FORCE_SINCE, "0.5");
    jdbcClient
        .sql("UPDATE instrument_reference SET instrument_type = NULL WHERE isin = :isin")
        .param("isin", THIRD)
        .update();

    var check =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "50"),
                modelRow(TUK75, SECOND, PAST_VERSION, "50"),
                modelRow(TUK75, THIRD, PAST_VERSION, "0")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(INVALID);
    assertThat(check.reasons())
        .containsExactly(new Reason(INSTRUMENT_WITHOUT_TRADING_TYPE, TUK75, THIRD));
    assertThat(applications()).isEmpty();
    assertThat(allocations.findLatestByFundAsOf(TUK75, PAST_VERSION))
        .extracting(ModelPortfolioAllocation::getEffectiveDate)
        .containsOnly(IN_FORCE_SINCE);
  }

  @Test
  void aFundLimitVersionWithANegativeReserveIsInvalidAndTheLimitsInForceStay() {
    fundLimits.save(
        FundLimit.builder()
            .fund(TUK00)
            .effectiveDate(IN_FORCE_SINCE)
            .reserveSoft(new BigDecimal("200000"))
            .reserveHard(new BigDecimal("100000"))
            .minTransaction(new BigDecimal("30000"))
            .build());

    var check =
        checkService.check(
            document(
                FUND_LIMIT,
                PAST_VERSION,
                Map.of(
                    "fund", TUK00.name(),
                    "effectiveDate", PAST_VERSION.toString(),
                    "reserveSoft", "-100000",
                    "reserveHard", "-200000",
                    "minTransaction", "30000")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(INVALID);
    assertThat(check.reasons())
        .containsExactly(
            new Reason(NEGATIVE_FUND_LIMIT, TUK00, null, "RESERVE_SOFT=-100000"),
            new Reason(NEGATIVE_FUND_LIMIT, TUK00, null, "RESERVE_HARD=-200000"));
    assertThat(applications()).isEmpty();
    assertThat(fundLimits.findLatestByFundAsOf(TUK00, PAST_VERSION))
        .map(FundLimit::getEffectiveDate)
        .contains(IN_FORCE_SINCE);
  }

  @Test
  void aPositionLimitVersionWithANegativeLimitIsInvalidAndTheLimitsInForceStay() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "45", "50");

    var check =
        checkService.check(
            document(
                POSITION_LIMIT, PAST_VERSION, positionRow(TUK75, FIRST, PAST_VERSION, "-2", "-1")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(INVALID);
    assertThat(check.reasons())
        .containsExactly(
            new Reason(
                NEGATIVE_POSITION_LIMIT, TUK75, FIRST, "softLimitPercent=-2, hardLimitPercent=-1"));
    assertThat(applications()).isEmpty();
    assertThat(positionLimits.findLatestByFundAsOf(TUK75, PAST_VERSION))
        .extracting(PositionLimit::getEffectiveDate)
        .containsOnly(IN_FORCE_SINCE);
  }

  @Test
  void aCapRaiseRefusedOverAnotherFundsConflictDoesNotLetTheModelApplyAboveTheStoredCap() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "45", "50");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    var limits =
        checkService.check(
            document(
                POSITION_LIMIT,
                PAST_VERSION,
                positionRow(TUK75, FIRST, PAST_VERSION, "55", "60"),
                positionRow(TUK75, SECOND, PAST_VERSION, "45", "50"),
                positionRow(TUK00, THIRD, PAST_VERSION, "18", "20")),
            WORKFLOW);
    var model =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55"),
                modelRow(TUK75, SECOND, PAST_VERSION, "45")),
            WORKFLOW);
    givenPositionLimit(TUK00, THIRD, PAST_VERSION, "17", "20");

    applyService.applyDue();

    assertThat(model.verdict()).isEqualTo(APPLICABLE);
    assertThat(applications())
        .containsExactly(
            new StoredApplication(limits.id(), "REFUSED", 0, 0),
            new StoredApplication(model.id(), "REFUSED", 0, 0));
    assertThat(allocations.findByFundAndEffectiveDate(TUK75, PAST_VERSION)).isEmpty();
  }

  @Test
  void aModelInstrumentWithAPositiveWeightAndNoStoredHardLimitIsRefusedWhenApplied() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "55", "60");
    var model =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55"),
                modelRow(TUK75, SECOND, PAST_VERSION, "45"),
                modelRow(TUK75, THIRD, PAST_VERSION, "0")),
            WORKFLOW);

    applyService.applyDue();

    assertThat(model.verdict()).isEqualTo(APPLICABLE);
    assertThat(applications()).containsExactly(new StoredApplication(model.id(), "REFUSED", 0, 0));
    entityManager.flush();
    assertThat(
            jdbcClient
                .sql(
                    "SELECT reasons FROM investment_official_values_application WHERE check_id = :id")
                .param("id", model.id())
                .query(String.class)
                .single())
        .contains(MODEL_WEIGHT_WITHOUT_A_STORED_HARD_LIMIT.name(), SECOND)
        .doesNotContain(THIRD);
    assertThat(allocations.findByFundAndEffectiveDate(TUK75, PAST_VERSION)).isEmpty();
  }

  @Test
  void aModelInstrumentRetiredAfterTheCheckIsRefusedWhenAppliedAndTheModelInForceStays() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "55", "60");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    givenAllocation(TUK75, FIRST, IN_FORCE_SINCE, "0.5");
    givenAllocation(TUK75, SECOND, IN_FORCE_SINCE, "0.5");
    var model =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55"),
                modelRow(TUK75, SECOND, PAST_VERSION, "45")),
            WORKFLOW);
    entityManager.flush();
    jdbcClient
        .sql("UPDATE instrument_reference SET active = false WHERE isin = :isin")
        .param("isin", SECOND)
        .update();
    entityManager.clear();

    applyService.applyDue();

    assertThat(model.verdict()).isEqualTo(APPLICABLE);
    assertThat(applications()).containsExactly(new StoredApplication(model.id(), "REFUSED", 0, 0));
    entityManager.flush();
    assertThat(
            jdbcClient
                .sql(
                    "SELECT reasons FROM investment_official_values_application WHERE check_id = :id")
                .param("id", model.id())
                .query(String.class)
                .single())
        .contains(MODEL_WEIGHT_ON_AN_INACTIVE_INSTRUMENT.name(), SECOND);
    assertThat(allocations.findLatestByFundAsOf(TUK75, PAST_VERSION))
        .extracting(ModelPortfolioAllocation::getEffectiveDate)
        .containsOnly(IN_FORCE_SINCE);
  }

  @Test
  void anOlderModelVersionWithAnInstrumentRetiredSinceIsStoredAsAdoptedHistory() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "55", "60");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    givenAllocation(TUK75, FIRST, PAST_VERSION, "0.5");
    givenAllocation(TUK75, SECOND, PAST_VERSION, "0.5");
    jdbcClient
        .sql("UPDATE instrument_reference SET active = false WHERE isin = :isin")
        .param("isin", THIRD)
        .update();
    var olderVersion = LocalDate.of(2026, 6, 1);

    var check =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                olderVersion,
                modelRow(TUK75, FIRST, olderVersion, "50"),
                modelRow(TUK75, THIRD, olderVersion, "50")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(APPLICABLE);
    assertThat(applications()).containsExactly(new StoredApplication(check.id(), "APPLIED", 2, 0));
  }

  @Test
  void anOlderModelVersionAboveTheHardLimitIsStoredAsAdoptedHistoryWithAWarning() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "45", "50");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    givenAllocation(TUK75, FIRST, PAST_VERSION, "0.5");
    givenAllocation(TUK75, SECOND, PAST_VERSION, "0.5");
    var olderVersion = LocalDate.of(2026, 6, 1);

    var check =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                olderVersion,
                modelRow(TUK75, FIRST, olderVersion, "55"),
                modelRow(TUK75, SECOND, olderVersion, "45")),
            WORKFLOW);
    applyService.applyDue();

    assertThat(check.verdict()).isEqualTo(APPLICABLE);
    assertThat(check.differences())
        .contains(new Difference(TUK75, FIRST, WEIGHT_PERCENT_ABOVE_HARD_LIMIT, "55", "50"));
    assertThat(allocations.findByFundAndEffectiveDate(TUK75, olderVersion)).hasSize(2);
    assertThat(applications()).containsExactly(new StoredApplication(check.id(), "APPLIED", 2, 0));
    then(notifications)
        .should()
        .sendMessage(
            """
            Official values applied: knowledge/example.md MODEL_PORTFOLIO version 01.06.2026, effective 2026-06-01
            Rows: 2 added, 0 already stored and linked
            Action: none, a newer version is in force, kept as adopted history: TUK75 %s weight 55%% above hard limit 50%% (check %d, %s)"""
                .formatted(FIRST, check.id(), PR),
            INVESTMENT,
            WARNING);
  }

  @Test
  void aModelIsMeasuredAgainstTheLimitsOfAnApplicableLisa2VersionNotYetStored() {
    givenPositionLimit(TUK75, FIRST, IN_FORCE_SINCE, "45", "50");
    givenPositionLimit(TUK75, SECOND, IN_FORCE_SINCE, "45", "50");
    checkService.check(
        document(
            POSITION_LIMIT,
            PAST_VERSION,
            positionRow(TUK75, FIRST, PAST_VERSION, "55", "60"),
            positionRow(TUK75, SECOND, PAST_VERSION, "45", "50")),
        WORKFLOW);

    var model =
        checkService.check(
            document(
                MODEL_PORTFOLIO,
                PAST_VERSION,
                modelRow(TUK75, FIRST, PAST_VERSION, "55"),
                modelRow(TUK75, SECOND, PAST_VERSION, "45")),
            WORKFLOW);

    assertThat(model.verdict()).isEqualTo(APPLICABLE);
    assertThat(model.reasons()).isEmpty();
  }

  @Test
  void aRefusalIsStoredWithItsReasons() {
    var check =
        checkService.check(
            document(
                POSITION_LIMIT, PAST_VERSION, positionRow(TUK75, FIRST, PAST_VERSION, "18", "20")),
            WORKFLOW);
    givenPositionLimit(TUK75, FIRST, PAST_VERSION, "17", "20");

    applyService.applyDue();

    entityManager.flush();
    assertThat(
            jdbcClient
                .sql(
                    "SELECT reasons FROM investment_official_values_application WHERE check_id = :id")
                .param("id", check.id())
                .query(String.class)
                .single())
        .contains(DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE.name());
  }

  private List<StoredApplication> applications() {
    entityManager.flush();
    return jdbcClient
        .sql(
            """
            SELECT check_id, outcome, rows_inserted, rows_linked
            FROM investment_official_values_application ORDER BY id
            """)
        .query(StoredApplication.class)
        .list();
  }

  private record StoredApplication(
      long checkId, String outcome, int rowsInserted, int rowsLinked) {}

  @SafeVarargs
  private static OfficialValuesCheckRequest document(
      OfficialValueKind kind, LocalDate effectiveFrom, Map<String, String>... rows) {
    return new OfficialValuesCheckRequest(
        "knowledge/example.md",
        "0123456789abcdef0123456789abcdef01234567",
        "%02d.%02d.%d"
            .formatted(
                effectiveFrom.getDayOfMonth(),
                effectiveFrom.getMonthValue(),
                effectiveFrom.getYear()),
        effectiveFrom,
        PR,
        "https://example.org/decision/1",
        kind,
        List.of(rows),
        null);
  }

  private static Map<String, String> positionRow(
      TulevaFund fund, String isin, LocalDate date, String soft, String hard) {
    return Map.of(
        "fund", fund.name(),
        "isin", isin,
        "effectiveDate", date.toString(),
        "softLimitPercent", soft,
        "hardLimitPercent", hard);
  }

  private static Map<String, String> fundRow(
      TulevaFund fund, LocalDate date, String minTransaction) {
    return Map.of(
        "fund",
        fund.name(),
        "effectiveDate",
        date.toString(),
        "reserveSoft",
        "200000",
        "reserveHard",
        "100000",
        "minTransaction",
        minTransaction);
  }

  private static Map<String, String> modelRow(
      TulevaFund fund, String isin, LocalDate date, String weight) {
    return Map.of(
        "fund",
        fund.name(),
        "isin",
        isin,
        "effectiveDate",
        date.toString(),
        "weightPercent",
        weight);
  }

  private void givenPositionLimit(
      TulevaFund fund, String isin, LocalDate date, String soft, String hard) {
    positionLimits.save(
        PositionLimit.builder()
            .fund(fund)
            .isin(isin)
            .effectiveDate(date)
            .softLimitPercent(new BigDecimal(soft))
            .hardLimitPercent(new BigDecimal(hard))
            .build());
  }

  private void givenAllocation(TulevaFund fund, String isin, LocalDate date, String weight) {
    allocations.save(
        ModelPortfolioAllocation.builder()
            .fund(fund)
            .isin(isin)
            .effectiveDate(date)
            .weight(new BigDecimal(weight))
            .build());
  }

  private static String nameOf(String isin) {
    return "Instrument " + isin;
  }

  private void inTheInstrumentReference(String isin) {
    jdbcClient
        .sql(
            """
            INSERT INTO instrument_reference (isin, display_name, instrument_type, asset_class)
            VALUES (:isin, :name, 'ETF', 'equity')
            """)
        .param("isin", isin)
        .param("name", nameOf(isin))
        .update();
  }
}
