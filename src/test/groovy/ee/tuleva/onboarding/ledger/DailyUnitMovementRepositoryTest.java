package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerParty.PartyType.PERSON;
import static java.math.BigDecimal.ZERO;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.time.ClockHolder;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({SavingsFundLedgerStackConfiguration.class, DailyUnitMovementRepository.class})
class DailyUnitMovementRepositoryTest {

  private static final LocalDate NAV_DATE = LocalDate.parse("2026-11-24");
  private static final BigDecimal NAV = new BigDecimal("1.1000");

  @Autowired SavingsFundLedger savingsFundLedger;
  @Autowired DailyUnitMovementRepository dailyUnitMovements;
  @Autowired EntityManager entityManager;

  PartyRef party = new PartyRef(PERSON, "38888888888");

  @AfterEach
  void tearDown() {
    ClockHolder.setDefaultClock();
  }

  @Test
  void sumsTheBookedSubscriptionsAndRedemptionsOfEachDayLatestFirst() {
    bookAt("2026-11-25T14:05:00Z");
    subscribe(new BigDecimal("1000.00"), new BigDecimal("909.09090"));
    subscribe(new BigDecimal("500.00"), new BigDecimal("454.54545"));
    bookAt("2026-11-26T14:05:00Z");
    redeem(new BigDecimal("100.00000"), new BigDecimal("110.00"));

    assertThat(movements())
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            List.of(
                new DailyUnitMovement(
                    LocalDate.parse("2026-11-26"),
                    ZERO,
                    ZERO,
                    new BigDecimal("100"),
                    new BigDecimal("110"),
                    new BigDecimal("1263.636")),
                new DailyUnitMovement(
                    LocalDate.parse("2026-11-25"),
                    new BigDecimal("1363.636"),
                    new BigDecimal("1500"),
                    ZERO,
                    ZERO,
                    new BigDecimal("1363.636"))));
  }

  @Test
  void leavesOutDaysWithoutUnitMovements() {
    bookAt("2026-11-25T14:05:00Z");
    savingsFundLedger.recordPaymentReceived(party, new BigDecimal("1000.00"), randomUUID());

    assertThat(movements()).isEmpty();
  }

  private List<DailyUnitMovement> movements() {
    entityManager.flush();
    return dailyUnitMovements.findSavingsFundMovementsLatestFirst();
  }

  private void bookAt(String instant) {
    ClockHolder.setClock(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
  }

  private void subscribe(BigDecimal cash, BigDecimal units) {
    var paymentId = randomUUID();
    savingsFundLedger.recordPaymentReceived(party, cash, paymentId);
    savingsFundLedger.reservePaymentForSubscription(party, cash, paymentId);
    savingsFundLedger.issueFundUnitsFromReserved(party, cash, units, NAV, NAV_DATE, paymentId);
  }

  private void redeem(BigDecimal units, BigDecimal cash) {
    var requestId = randomUUID();
    savingsFundLedger.reserveFundUnitsForRedemption(party, units, requestId);
    savingsFundLedger.redeemFundUnitsFromReserved(party, units, cash, NAV, NAV_DATE, requestId);
  }
}
