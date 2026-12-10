package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.FUND_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.ISIN_NOT_IN_INSTRUMENT_REFERENCE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.UNPARSEABLE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.EFFECTIVE_DATE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.HARD_LIMIT_PERCENT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.MIN_TRANSACTION;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.SOFT_LIMIT_PERCENT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.WEIGHT_PERCENT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.APPLICABLE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.INVALID;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
  OfficialValuesCheckIT.FixedClock.class
})
class OfficialValuesCheckIT {

  private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
  private static final LocalDate IN_FORCE_SINCE = LocalDate.of(2026, 1, 1);
  private static final LocalDate NEW_VERSION = LocalDate.of(2026, 12, 1);
  private static final String KEPT = "XS0000000013";
  private static final String CHANGED = "XS0000000021";
  private static final String ADDED = "XS0000000039";
  private static final String DROPPED = "XS0000000047";
  private static final String UNKNOWN = "XS0000000054";
  private static final StatedMachine WORKFLOW =
      new StatedMachine("officialvaluestest", "https://example.org/runs/1", "jti-1");

  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, ZoneId.of("Europe/Tallinn"));
    }
  }

  @Autowired OfficialValuesCheckService service;
  @Autowired OfficialValuesCheckRepository checks;
  @Autowired PositionLimitRepository positionLimits;
  @Autowired FundLimitRepository fundLimits;
  @Autowired ModelPortfolioAllocationRepository allocations;
  @Autowired JdbcClient jdbcClient;
  @Autowired EntityManager entityManager;

  @MockitoBean OperationsNotificationService notifications;

  @BeforeEach
  void instrumentsAreKnown() {
    List.of(KEPT, CHANGED, ADDED, DROPPED).forEach(this::inTheInstrumentReference);
  }

  @Test
  void limitsThatDifferFromTheDatabaseAreStoredAsExactlyThoseDifferencesAndNothingIsApplied() {
    givenPositionLimit(TUK75, KEPT, "20", "25");
    givenPositionLimit(TUK75, CHANGED, "10", "15");
    givenPositionLimit(TUK75, DROPPED, "5", "8");

    var check =
        service.check(
            document(
                POSITION_LIMIT,
                positionRow(TUK75, KEPT, "20.00", "25"),
                positionRow(TUK75, CHANGED, "12", "15"),
                positionRow(TUK75, ADDED, "7", "9")),
            WORKFLOW);

    entityManager.flush();
    entityManager.clear();
    var stored = checks.findById(check.id()).orElseThrow().stored();
    assertThat(stored.verdict()).isEqualTo(APPLICABLE);
    assertThat(stored.reasons()).isEmpty();
    assertThat(stored.differences())
        .containsExactly(
            new Difference(TUK75, CHANGED, SOFT_LIMIT_PERCENT, "12", "10"),
            new Difference(TUK75, ADDED, SOFT_LIMIT_PERCENT, "7", null),
            new Difference(TUK75, ADDED, HARD_LIMIT_PERCENT, "9", null),
            new Difference(TUK75, DROPPED, SOFT_LIMIT_PERCENT, null, "5"),
            new Difference(TUK75, DROPPED, HARD_LIMIT_PERCENT, null, "8"));
    assertThat(stored.actor()).isEqualTo(WORKFLOW.actor());
    assertThat(stored.statementKeyId()).isEqualTo(WORKFLOW.keyId());
    assertThat(stored.receivedAt()).isEqualTo(NOW);
    assertThat(positionLimits.findAll()).hasSize(3);
    then(notifications).should().sendMessage(anyString(), any(), any());
  }

  @Test
  void limitsEqualToTheDatabaseStoreAnApplicableCheckWithoutDifferencesAndPostNothing() {
    givenPositionLimit(TUK75, KEPT, "20", "25");

    var check =
        service.check(
            document(POSITION_LIMIT, positionRow(TUK75, KEPT, "20.0", "25.00")), WORKFLOW);

    assertThat(check.verdict()).isEqualTo(APPLICABLE);
    assertThat(check.differences()).isEmpty();
    then(notifications).shouldHaveNoInteractions();
  }

  @Test
  void aDifferenceOnlyOnAnIsinTheDocumentNoLongerNamesIsStoredButNotPosted() {
    givenPositionLimit(TUK75, KEPT, "20", "25");
    givenPositionLimit(TUK75, DROPPED, "5", "8");

    var check =
        service.check(document(POSITION_LIMIT, positionRow(TUK75, KEPT, "20", "25")), WORKFLOW);

    assertThat(check.verdict()).isEqualTo(APPLICABLE);
    assertThat(check.differences())
        .containsExactly(
            new Difference(TUK75, DROPPED, SOFT_LIMIT_PERCENT, null, "5"),
            new Difference(TUK75, DROPPED, HARD_LIMIT_PERCENT, null, "8"));
    then(notifications).shouldHaveNoInteractions();
  }

  @Test
  void aModelWeightTheDocumentSetsToZeroWhileTheDatabaseStillHoldsItIsPosted() {
    givenAllocation(TUK75, KEPT, "0.6");
    givenAllocation(TUK75, DROPPED, "0.4");

    var check =
        service.check(
            document(
                MODEL_PORTFOLIO,
                allocationRow(TUK75, KEPT, "100.00"),
                allocationRow(TUK75, DROPPED, "0")),
            WORKFLOW);

    assertThat(check.differences())
        .contains(new Difference(TUK75, DROPPED, WEIGHT_PERCENT, null, "40"));
    then(notifications).should().sendMessage(anyString(), any(), any());
  }

  @Test
  void aDocumentThatCouldNotBeParsedIsStoredAsUnparseableWithoutAVersionAndIsPosted() {
    var check =
        service.check(
            new OfficialValuesCheckRequest(
                "knowledge/example.md",
                "0123456789abcdef0123456789abcdef01234567",
                null,
                null,
                null,
                null,
                FUND_LIMIT,
                List.of(),
                "table width differs"),
            WORKFLOW);

    var stored = checks.findById(check.id()).orElseThrow().stored();
    assertThat(stored.verdict()).isEqualTo(INVALID);
    assertThat(stored.reasons())
        .containsExactly(new Reason(UNPARSEABLE, null, null, "table width differs"));
    assertThat(stored.version()).isNull();
    then(notifications).should().sendMessage(anyString(), any(), any());
  }

  @Test
  void anIsinMissingFromTheInstrumentReferenceMakesTheVersionInvalidAndIsPosted() {
    var check =
        service.check(document(POSITION_LIMIT, positionRow(TUK75, UNKNOWN, "7", "9")), WORKFLOW);

    assertThat(check.verdict()).isEqualTo(INVALID);
    assertThat(check.reasons())
        .containsExactly(new Reason(ISIN_NOT_IN_INSTRUMENT_REFERENCE, TUK75, UNKNOWN));
    then(notifications).should().sendMessage(anyString(), any(), any());
  }

  @Test
  void aDifferentValueAlreadyStoredForTheVersionsOwnDateCannotBeOverwrittenAndIsInvalid() {
    positionLimits.save(
        PositionLimit.builder()
            .fund(TUK75)
            .isin(CHANGED)
            .effectiveDate(NEW_VERSION)
            .softLimitPercent(new BigDecimal("10"))
            .hardLimitPercent(new BigDecimal("15"))
            .build());

    var check =
        service.check(document(POSITION_LIMIT, positionRow(TUK75, CHANGED, "12", "15")), WORKFLOW);

    assertThat(check.verdict()).isEqualTo(INVALID);
    assertThat(check.reasons())
        .containsExactly(new Reason(DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE, TUK75, CHANGED));
    assertThat(check.differences())
        .containsExactly(new Difference(TUK75, CHANGED, SOFT_LIMIT_PERCENT, "12", "10"));
  }

  @Test
  void aFundLimitThatDiffersFromTheOneInForceIsStoredAsADifference() {
    fundLimits.save(
        FundLimit.builder()
            .fund(TUK00)
            .effectiveDate(IN_FORCE_SINCE)
            .reserveSoft(new BigDecimal("200000"))
            .reserveHard(new BigDecimal("100000"))
            .minTransaction(new BigDecimal("50000"))
            .build());

    var check =
        service.check(
            document(
                FUND_LIMIT,
                Map.of(
                    "fund", "TUK00",
                    "effectiveDate", NEW_VERSION.toString(),
                    "reserveSoft", "200000",
                    "reserveHard", "100000",
                    "minTransaction", "40000")),
            WORKFLOW);

    assertThat(check.verdict()).isEqualTo(APPLICABLE);
    assertThat(check.differences())
        .containsExactly(new Difference(TUK00, null, MIN_TRANSACTION, "40000", "50000"));
  }

  @Test
  void aModelPortfolioWeightWithinTheDocumentsRoundingIsNoDifferenceButANewVersionDateIs() {
    givenAllocation(TUK75, KEPT, "0.6000400");
    givenAllocation(TUK75, CHANGED, "0.3999600");

    var check =
        service.check(
            document(
                MODEL_PORTFOLIO,
                allocationRow(TUK75, KEPT, "60.00"),
                allocationRow(TUK75, CHANGED, "39.90"),
                allocationRow(TUK75, ADDED, "0.10")),
            WORKFLOW);

    assertThat(check.verdict()).isEqualTo(APPLICABLE);
    assertThat(check.differences())
        .containsExactly(
            new Difference(TUK75, null, EFFECTIVE_DATE, "2026-12-01", "2026-01-01"),
            new Difference(TUK75, CHANGED, WEIGHT_PERCENT, "39.90", "39.996"),
            new Difference(TUK75, ADDED, WEIGHT_PERCENT, "0.10", null));
    assertThat(allocations.findAll()).hasSize(2);
  }

  private static OfficialValuesCheckRequest document(
      OfficialValueKind kind, Map<String, String>... rows) {
    return new OfficialValuesCheckRequest(
        "knowledge/example.md",
        "0123456789abcdef0123456789abcdef01234567",
        "01.12.2026",
        NEW_VERSION,
        "https://example.org/pull/1",
        "https://example.org/decision/1",
        kind,
        List.of(rows),
        null);
  }

  private static Map<String, String> positionRow(
      TulevaFund fund, String isin, String soft, String hard) {
    return Map.of(
        "fund",
        fund.name(),
        "isin",
        isin,
        "effectiveDate",
        NEW_VERSION.toString(),
        "softLimitPercent",
        soft,
        "hardLimitPercent",
        hard);
  }

  private static Map<String, String> allocationRow(TulevaFund fund, String isin, String weight) {
    return Map.of(
        "fund",
        fund.name(),
        "isin",
        isin,
        "effectiveDate",
        NEW_VERSION.toString(),
        "weightPercent",
        weight);
  }

  private void givenPositionLimit(TulevaFund fund, String isin, String soft, String hard) {
    positionLimits.save(
        PositionLimit.builder()
            .fund(fund)
            .isin(isin)
            .effectiveDate(IN_FORCE_SINCE)
            .softLimitPercent(new BigDecimal(soft))
            .hardLimitPercent(new BigDecimal(hard))
            .build());
  }

  private void givenAllocation(TulevaFund fund, String isin, String weight) {
    allocations.save(
        ModelPortfolioAllocation.builder()
            .fund(fund)
            .isin(isin)
            .effectiveDate(IN_FORCE_SINCE)
            .weight(new BigDecimal(weight))
            .build());
  }

  private void inTheInstrumentReference(String isin) {
    jdbcClient
        .sql(
            """
            INSERT INTO instrument_reference (isin, display_name, instrument_type, asset_class)
            VALUES (:isin, :isin, 'FUND', 'equity')
            """)
        .param("isin", isin)
        .update();
  }
}
