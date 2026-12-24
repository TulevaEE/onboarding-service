package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.sampleAuthenticatedPersonAndMember;
import static ee.tuleva.onboarding.auth.role.RoleType.PERSON;
import static ee.tuleva.onboarding.currency.Currency.EUR;
import static ee.tuleva.onboarding.event.TrackableEventType.MINOR_REDEMPTION;
import static ee.tuleva.onboarding.event.TrackableEventType.SAVINGS_FUND_REDEMPTION_REQUESTED;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.auth.ClientConnection;
import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson;
import ee.tuleva.onboarding.auth.role.Role;
import ee.tuleva.onboarding.company.BoardMembershipService;
import ee.tuleva.onboarding.event.TrackableEvent;
import ee.tuleva.onboarding.ledger.LedgerAccount;
import ee.tuleva.onboarding.ledger.LedgerService;
import ee.tuleva.onboarding.ledger.SavingsFundLedger;
import ee.tuleva.onboarding.ledger.UnitBalanceViolationException;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.FundNavProvider;
import ee.tuleva.onboarding.savings.SavingFundDeadlinesService;
import ee.tuleva.onboarding.savings.SavingsFundOnboardingService;
import ee.tuleva.onboarding.savings.fund.IbanWhitelistService;
import ee.tuleva.onboarding.savings.fund.SavingFundPaymentRepository;
import ee.tuleva.onboarding.savings.fund.notification.RedemptionRequestedEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class RedemptionServiceTest {

  @Mock private RedemptionRequestRepository redemptionRequestRepository;
  @Mock private RedemptionStatusService redemptionStatusService;
  @Mock private LedgerService ledgerService;
  @Mock private SavingsFundLedger savingsFundLedger;
  @Mock private SavingsFundOnboardingService savingsFundOnboardingService;
  @Mock private BoardMembershipService boardMembershipService;
  @Mock private FundNavProvider navProvider;
  @Mock private SavingFundPaymentRepository savingFundPaymentRepository;
  @Mock private IbanWhitelistService ibanWhitelistService;
  @Mock private SavingFundDeadlinesService deadlinesService;
  @Mock private Clock clock;
  @Mock private ApplicationEventPublisher applicationEventPublisher;
  @Mock private ClientConnection clientConnection;

  @InjectMocks private RedemptionService redemptionService;

  private static final String PARENT_CODE = "38812121215";
  private static final String CHILD_CODE = "61506150006";
  private static final String IBAN = "EE471000001020145685";
  private static final BigDecimal AMOUNT = new BigDecimal("50.00");
  private static final UUID REQUEST_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final Instant REQUESTED_AT = Instant.parse("2025-09-29T15:00:00Z");
  private static final Instant CANCELLATION_DEADLINE = Instant.parse("2025-09-30T13:00:00Z");
  private static final Instant PAYOUT_DEADLINE = Instant.parse("2025-10-01T13:00:00Z");
  private static final ClientOrigin REQUESTED_FROM =
      new ClientOrigin("203.0.113.7", "EE", "Mozilla/5.0");

  @Test
  void createRedemptionRequest_whileRepresentingChild_publishesMinorRedemptionEvent() {
    AuthenticatedPerson parentRepresentingChild = parentRepresentingChild();
    givenRedeemable(new PartyId(PartyId.Type.PERSON, CHILD_CODE));
    given(clientConnection.origin()).willReturn(REQUESTED_FROM);

    redemptionService.createRedemptionRequest(parentRepresentingChild, AMOUNT, EUR, IBAN);

    verify(applicationEventPublisher)
        .publishEvent(
            new TrackableEvent(
                parentRepresentingChild,
                MINOR_REDEMPTION,
                Map.of(
                    "childPersonalCode", CHILD_CODE,
                    "redemptionRequestId", REQUEST_ID,
                    "amount", AMOUNT)));
  }

  @Test
  void createRedemptionRequest_actingAsSelf_publishesNoMinorRedemptionEvent() {
    AuthenticatedPerson self = sampleAuthenticatedPersonAndMember().build();
    givenRedeemable(PartyId.from(self));
    given(clientConnection.origin()).willReturn(REQUESTED_FROM);

    redemptionService.createRedemptionRequest(self, AMOUNT, EUR, IBAN);

    then(applicationEventPublisher)
        .should(never())
        .publishEvent(
            argThat(
                (ApplicationEvent event) ->
                    event instanceof TrackableEvent trackable
                        && trackable.getType() == MINOR_REDEMPTION));
  }

  @Test
  void createRedemptionRequest_recordsTheRequestWithItsAmountAndTheOriginItWasRequestedFrom() {
    AuthenticatedPerson self = sampleAuthenticatedPersonAndMember().build();
    givenRedeemable(PartyId.from(self));
    given(clientConnection.origin()).willReturn(REQUESTED_FROM);

    redemptionService.createRedemptionRequest(self, AMOUNT, EUR, IBAN);

    then(applicationEventPublisher)
        .should()
        .publishEvent(
            new TrackableEvent(
                self,
                SAVINGS_FUND_REDEMPTION_REQUESTED,
                Map.of(
                    "redemptionRequestId", REQUEST_ID,
                    "amount", AMOUNT,
                    "ipAddress", "203.0.113.7",
                    "country", "EE",
                    "userAgent", "Mozilla/5.0")));
  }

  @Test
  void createRedemptionRequest_keepsTheOriginItWasRequestedFromOnTheRequest() {
    AuthenticatedPerson self = sampleAuthenticatedPersonAndMember().build();
    givenRedeemable(PartyId.from(self));
    given(clientConnection.origin()).willReturn(REQUESTED_FROM);

    RedemptionRequest request = redemptionService.createRedemptionRequest(self, AMOUNT, EUR, IBAN);

    assertThat(request.getRequestOrigin()).isEqualTo(REQUESTED_FROM);
  }

  @Test
  void createRedemptionRequest_whileRepresentingChild_recordsTheRequestUnderTheActingParent() {
    AuthenticatedPerson parentRepresentingChild = parentRepresentingChild();
    givenRedeemable(new PartyId(PartyId.Type.PERSON, CHILD_CODE));
    given(clientConnection.origin()).willReturn(REQUESTED_FROM);

    redemptionService.createRedemptionRequest(parentRepresentingChild, AMOUNT, EUR, IBAN);

    then(applicationEventPublisher)
        .should()
        .publishEvent(
            new TrackableEvent(
                parentRepresentingChild,
                SAVINGS_FUND_REDEMPTION_REQUESTED,
                Map.of(
                    "redemptionRequestId", REQUEST_ID,
                    "amount", AMOUNT,
                    "ipAddress", "203.0.113.7",
                    "country", "EE",
                    "userAgent", "Mozilla/5.0")));
  }

  @Test
  void createRedemptionRequest_publishesTheCanonicalIbanRequestTimeAndDeadlinesOfTheRequest() {
    AuthenticatedPerson self = sampleAuthenticatedPersonAndMember().build();
    PartyId selfParty = PartyId.from(self);
    givenRedeemable(selfParty);
    given(deadlinesService.getCancellationDeadline(any(RedemptionRequest.class)))
        .willReturn(CANCELLATION_DEADLINE);
    given(deadlinesService.getFulfillmentDeadline(any(RedemptionRequest.class)))
        .willReturn(PAYOUT_DEADLINE);
    given(clientConnection.origin()).willReturn(REQUESTED_FROM);

    redemptionService.createRedemptionRequest(self, AMOUNT, EUR, "ee47 1000 0010 2014 5685");

    verify(applicationEventPublisher)
        .publishEvent(
            new RedemptionRequestedEvent(
                REQUEST_ID,
                self.getUserIdOrThrow(),
                selfParty,
                AMOUNT,
                new BigDecimal("50.00000"),
                IBAN,
                REQUESTED_AT,
                CANCELLATION_DEADLINE,
                PAYOUT_DEADLINE));
  }

  @Test
  void
      createRedemptionRequest_losingAConcurrentRequestForTheSameUnits_isRefusedAsInsufficientUnits() {
    var member = sampleAuthenticatedPersonAndMember().build();
    givenRedeemable(PartyId.from(member));
    given(savingsFundLedger.reserveFundUnitsForRedemption(any(), any(), any()))
        .willThrow(
            new UnitBalanceViolationException(
                "FUND_UNITS", new BigDecimal("10.00000"), new BigDecimal("50.00000")));

    assertThatThrownBy(() -> redemptionService.createRedemptionRequest(member, AMOUNT, EUR, IBAN))
        .isInstanceOf(InsufficientFundUnitsException.class);
  }

  @Test
  void createRedemptionRequest_withNoUnitsHeld_isRefusedAsInsufficientUnits() {
    var member = sampleAuthenticatedPersonAndMember().build();
    givenHolding(PartyId.from(member), ZERO);

    assertThatThrownBy(
            () ->
                redemptionService.createRedemptionRequest(
                    member, new BigDecimal("0.01"), EUR, IBAN))
        .isInstanceOf(InsufficientFundUnitsException.class);
  }

  private void givenRedeemable(PartyId party) {
    givenHolding(party, new BigDecimal("1000.00"));
    given(redemptionRequestRepository.save(any()))
        .willAnswer(
            invocation -> {
              RedemptionRequest req = invocation.getArgument(0);
              req.setId(REQUEST_ID);
              req.setRequestedAt(REQUESTED_AT);
              return req;
            });
  }

  private void givenHolding(PartyId party, BigDecimal units) {
    given(savingsFundOnboardingService.isOnboardingCompleted(party)).willReturn(true);
    given(savingFundPaymentRepository.findWithdrawableIbans(party)).willReturn(List.of(IBAN));
    given(navProvider.getDisplayNav(any())).willReturn(new BigDecimal("1.00"));
    LedgerAccount account = mock(LedgerAccount.class, RETURNS_DEEP_STUBS);
    given(account.getBalance()).willReturn(units.negate());
    given(ledgerService.getPartyAccount(any(), any(), any())).willReturn(account);
  }

  private AuthenticatedPerson parentRepresentingChild() {
    return AuthenticatedPerson.builder()
        .personalCode(PARENT_CODE)
        .firstName("PARENT")
        .lastName("PERSON")
        .userId(100L)
        .role(new Role(PERSON, CHILD_CODE, "Mari Maasikas"))
        .build();
  }
}
