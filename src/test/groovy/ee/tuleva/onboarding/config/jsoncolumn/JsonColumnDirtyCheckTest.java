package ee.tuleva.onboarding.config.jsoncolumn;

import static ee.tuleva.onboarding.auth.UserFixture.sampleUserNonMember;
import static ee.tuleva.onboarding.country.CountryFixture.countryFixture;
import static ee.tuleva.onboarding.mandate.MandateFixture.aThirdPillarPartialWithdrawalMandateDetails;
import static ee.tuleva.onboarding.pillar.Pillar.THIRD;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.event.EventLog;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.details.MandateDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails.FundWithdrawalAmount;
import ee.tuleva.onboarding.mandate.details.RejoinCancellationMandateDetails;
import ee.tuleva.onboarding.mandate.details.RejoinMandateDetails;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

@DataJpaTest
class JsonColumnDirtyCheckTest {

  @Autowired private TestEntityManager entityManager;

  @Test
  void entityWhoseJsonOnlyReadsBackAsOtherTypesIsNotUpdatedOnALaterFlush() {
    entityManager.persistAndFlush(eventLog(decimalAndDateData()));

    assertThat(updatesOnFlush()).isZero();
  }

  @Test
  void entityWhoseJsonValueHasNoEqualsIsNotUpdatedOnALaterFlush() {
    entityManager.persistAndFlush(rejoinMandate());

    assertThat(updatesOnFlush()).isZero();
  }

  @Test
  void entityWhoseJsonHoldsADoubleWrittenInExponentFormIsNotUpdatedOnALaterFlush() {
    entityManager.persistAndFlush(eventLog(Map.of("fundSize", 1.0E7)));

    assertThat(updatesOnFlush()).isZero();
  }

  @Test
  void changeInsideAJsonColumnIsWritten() {
    var eventLog = entityManager.persistAndFlush(eventLog(decimalAndDateData()));
    eventLog.getData().put("units", new BigDecimal("3"));
    entityManager.flush();
    entityManager.clear();

    assertThat(entityManager.find(EventLog.class, eventLog.getId()).getData())
        .containsEntry("units", 3);
  }

  @Test
  void decimalChangeInsideAJsonColumnBeyondDoublePrecisionIsWritten() {
    var eventLog = entityManager.persistAndFlush(eventLog(decimalAndDateData()));
    eventLog.getData().put("navPerUnit", new BigDecimal("1.0000000000000001"));

    assertThat(updatesOnFlush()).isOne();
  }

  @Test
  void changeBetweenDecimalsThatAreEqualAsDoublesIsWritten() {
    var eventLog =
        entityManager.persistAndFlush(
            eventLog(Map.of("navPerUnit", new BigDecimal("1.0000000000000001"))));
    eventLog.getData().put("navPerUnit", new BigDecimal("1.0"));

    assertThat(updatesOnFlush()).isOne();
    entityManager.clear();
    assertThat(entityManager.find(EventLog.class, eventLog.getId()).getData())
        .containsEntry("navPerUnit", new BigDecimal("1.0"));
  }

  @Test
  void scaleChangeInsideAJsonColumnIsWritten() {
    var eventLog = entityManager.persistAndFlush(eventLog(decimalAndDateData()));
    eventLog.getData().put("amount", new BigDecimal("2.5"));

    assertThat(updatesOnFlush()).isOne();
  }

  @Test
  void scaleChangeInsideMandateDetailsIsWritten() {
    var mandate = entityManager.persistAndFlush(mandateWith(withdrawalOf(new BigDecimal("12.5"))));
    mandate.setDetails(withdrawalOf(new BigDecimal("12.50")));

    assertThat(updatesOnFlush()).isOne();
  }

  @Test
  void changeToAnotherColumnOfAnEntityWhoseJsonOnlyReadsBackAsOtherTypesIsWritten() {
    var eventLog = entityManager.persistAndFlush(eventLog(decimalAndDateData()));
    eventLog.setType("CHANGED_TYPE");
    entityManager.flush();
    entityManager.clear();

    assertThat(entityManager.find(EventLog.class, eventLog.getId()).getType())
        .isEqualTo("CHANGED_TYPE");
  }

  @Test
  void replacedJsonValueWithoutEqualsIsWritten() {
    var mandate = entityManager.persistAndFlush(rejoinMandate());
    mandate.setDetails(new RejoinCancellationMandateDetails());

    assertThat(updatesOnFlush()).isOne();
  }

  private long updatesOnFlush() {
    var statistics =
        entityManager
            .getEntityManager()
            .getEntityManagerFactory()
            .unwrap(SessionFactory.class)
            .getStatistics();
    var wasEnabled = statistics.isStatisticsEnabled();
    statistics.clear();
    statistics.setStatisticsEnabled(true);
    try {
      entityManager.flush();
      return statistics.getEntityUpdateCount();
    } finally {
      statistics.setStatisticsEnabled(wasEnabled);
    }
  }

  private static EventLog eventLog(Map<String, Object> data) {
    return EventLog.builder()
        .principal("38888888888")
        .type("JSON_DIRTY_CHECK")
        .timestamp(Instant.parse("2026-03-07T10:00:00Z"))
        .data(new HashMap<>(data))
        .build();
  }

  private static Map<String, Object> decimalAndDateData() {
    return Map.of(
        "units", new BigDecimal("2"),
        "navPerUnit", new BigDecimal("1.0"),
        "amount", new BigDecimal("2.50"),
        "accrualDate", LocalDate.of(2026, 3, 7));
  }

  private Mandate rejoinMandate() {
    return mandateWith(new RejoinMandateDetails());
  }

  private Mandate mandateWith(MandateDetails details) {
    var user = entityManager.persistAndFlush(sampleUserNonMember().id(null).build());
    return Mandate.builder()
        .user(user)
        .address(countryFixture().build())
        .metadata(new HashMap<>())
        .details(details)
        .build();
  }

  private static PartialWithdrawalMandateDetails withdrawalOf(BigDecimal units) {
    return new PartialWithdrawalMandateDetails(
        THIRD,
        aThirdPillarPartialWithdrawalMandateDetails.getBankAccountDetails(),
        List.of(new FundWithdrawalAmount("EE3600109435", 100, units)),
        "EST");
  }
}
