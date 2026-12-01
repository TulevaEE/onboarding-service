package ee.tuleva.onboarding.savings;

import static ee.tuleva.onboarding.party.PartyId.Type.LEGAL_ENTITY;
import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RETURNED;
import static ee.tuleva.onboarding.savings.SavingFundPaymentFixture.aPayment;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.party.PartyId;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class SavingFundPaymentTest {

  @Test
  void toStringOmitsPersonalAndFreeTextData() {
    var payment =
        aPayment()
            .status(RETURNED)
            .partyId(new PartyId(PERSON, "38888888888"))
            .description("Testi Testija payment 38888888888")
            .remitterIban("EE000000000000000000")
            .remitterName("Testi Testija")
            .remitterIdCode("38888888888")
            .beneficiaryIban("EE111111111111111111")
            .beneficiaryName("Testa Testija")
            .beneficiaryIdCode("49999999999")
            .returnReason("Returned on request of Testi Testija")
            .build();

    var string = payment.toString();

    assertThat(string)
        .contains(payment.getId().toString(), RETURNED.name())
        .doesNotContain(
            "Testi Testija",
            "Testa Testija",
            "38888888888",
            "49999999999",
            "EE000000000000000000",
            "EE111111111111111111",
            "Returned on request");
  }

  @Test
  void equalityStillCoversExcludedFields() {
    var builder = aPayment().remitterName("Testi Testija");
    var payment = builder.build();

    assertThat(builder.build()).isEqualTo(payment).hasSameHashCodeAs(payment);
    assertThat(builder.remitterName("Testa Testija").build()).isNotEqualTo(payment);
  }

  @Test
  void isPaidByTheUnitHolderWhenVerificationRecordedNoThirdParty() {
    var payment =
        aPayment()
            .partyId(new PartyId(PERSON, "61506150006"))
            .remitterIdCode(null)
            .thirdPartyDeposit(false)
            .build();

    assertThat(payment.paidByUnitHolder()).isTrue();
  }

  @Test
  void isNotPaidByTheUnitHolderWhenVerificationRecordedAThirdParty() {
    var payment =
        aPayment()
            .partyId(new PartyId(PERSON, "61506150006"))
            .remitterIdCode("38888888888")
            .thirdPartyDeposit(true)
            .build();

    assertThat(payment.paidByUnitHolder()).isFalse();
  }

  @Test
  void isPaidByTheUnitHolderWhenAPaymentVerifiedBeforeTheVerdictWasRecordedCameFromTheirOwnCode() {
    var payment =
        aPayment()
            .partyId(new PartyId(PERSON, "61506150006"))
            .remitterIdCode("61506150006")
            .thirdPartyDeposit(null)
            .build();

    assertThat(payment.paidByUnitHolder()).isTrue();
  }

  @Test
  void
      isNotPaidByTheUnitHolderWhenAPaymentVerifiedBeforeTheVerdictWasRecordedCameFromAnotherCode() {
    var payment =
        aPayment()
            .partyId(new PartyId(PERSON, "61506150006"))
            .remitterIdCode("38812121215")
            .thirdPartyDeposit(null)
            .build();

    assertThat(payment.paidByUnitHolder()).isFalse();
  }

  @Test
  void cannotTellWhoPaidWithoutAVerdictOrARemitterCode() {
    var payment =
        aPayment()
            .partyId(new PartyId(PERSON, "61506150006"))
            .remitterIdCode(null)
            .thirdPartyDeposit(null)
            .build();

    assertThat(payment.paidByUnitHolder()).isNull();
  }

  @Test
  void cannotTellWhoPaidFromARemitterIdentifierThatIsNoEstonianCode() {
    var payment =
        aPayment()
            .partyId(new PartyId(PERSON, "61506150006"))
            .remitterIdCode("P13694547")
            .thirdPartyDeposit(null)
            .build();

    assertThat(payment.paidByUnitHolder()).isNull();
  }

  @Test
  void isPaidByTheCompanyThatHoldsTheUnitsFromItsOwnRegistryCode() {
    var payment =
        aPayment()
            .partyId(new PartyId(LEGAL_ENTITY, "12345678"))
            .remitterIdCode("12345678")
            .thirdPartyDeposit(null)
            .build();

    assertThat(payment.paidByUnitHolder()).isTrue();
  }

  private static final Instant CUTOFF = Instant.parse("2025-10-01T13:00:00Z");

  @Test
  void isDueForReservationByTheCutoffItWasReceivedBefore() {
    var payment = aPayment().receivedBefore(CUTOFF.minusSeconds(1)).build();

    assertThat(payment.isDueForReservationBy(CUTOFF)).isTrue();
  }

  @Test
  void isNotDueForReservationByTheCutoffItWasReceivedAt() {
    var payment = aPayment().receivedBefore(CUTOFF).build();

    assertThat(payment.isDueForReservationBy(CUTOFF)).isFalse();
  }

  @Test
  void isNotDueForReservationOnceCancelled() {
    var payment =
        aPayment()
            .receivedBefore(CUTOFF.minusSeconds(1))
            .cancelledAt(CUTOFF.minusSeconds(1))
            .build();

    assertThat(payment.isDueForReservationBy(CUTOFF)).isFalse();
  }

  @Test
  void isNotDueForReservationBeforeTheBankHasReportedItReceived() {
    var payment = aPayment().receivedBefore(null).build();

    assertThat(payment.isDueForReservationBy(CUTOFF)).isFalse();
  }

  @Test
  void hasKeptItsStatusSinceAMomentAfterItsLastStatusChange() {
    var payment = aPayment().statusChangedAt(CUTOFF.minusSeconds(1)).build();

    assertThat(payment.hasKeptStatusSince(CUTOFF)).isTrue();
  }

  @Test
  void hasNotKeptItsStatusSinceAMomentItsStatusChangedAt() {
    var payment = aPayment().statusChangedAt(CUTOFF).build();

    assertThat(payment.hasKeptStatusSince(CUTOFF)).isFalse();
  }
}
