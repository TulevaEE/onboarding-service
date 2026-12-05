package ee.tuleva.onboarding.admin;

import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.BAD_SIGNATURE;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.BODY_MISMATCH;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.EXPIRED;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.ISSUED_IN_THE_FUTURE;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.MALFORMED;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.METHOD_MISMATCH;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.NOT_A_TULEVA_ADDRESS;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.PATH_MISMATCH;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.REPLAYED;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.TOO_LONG_LIVED;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.UNKNOWN_KEY;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.WRONG_AUDIENCE;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.BODY;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.DASHBOARD_KEY_ID;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.METHOD;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.OPERATOR;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.OPERATOR_NAME;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.PATH;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.STATEMENT_ID;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.anotherP256Key;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.claims;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.header;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.pinningTheDashboardKey;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.signed;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.signedByTheDashboard;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

class OperatorStatementVerifierTest {

  private static final Instant NOW = Instant.parse("2026-12-02T09:30:00Z");

  private final JdbcOperatorStatementUses uses = mock(JdbcOperatorStatementUses.class);
  private final OperatorStatementVerifier verifier =
      new OperatorStatementVerifier(pinningTheDashboardKey(), uses, Clock.fixed(NOW, UTC));

  @BeforeEach
  void everyStatementIsAFirstUse() {
    given(uses.firstUse(anyString())).willReturn(true);
  }

  @Test
  void aStatementSignedWithThePinnedDashboardKeyNamesTheActingPerson() {
    var statement = signedByTheDashboard(claims(NOW).build());

    assertThat(verifier.verify(statement, METHOD, PATH, BODY))
        .isEqualTo(new StatedOperator(OPERATOR, OPERATOR_NAME, STATEMENT_ID));
  }

  @Test
  void anAcceptedStatementSpendsItsJti() {
    verifier.verify(signedByTheDashboard(claims(NOW).build()), METHOD, PATH, BODY);

    then(uses).should().firstUse(STATEMENT_ID);
  }

  @Test
  void theActingPersonIsNamedByTheirAddressInLowerCase() {
    var statement = signedByTheDashboard(claims(NOW).subject("Operator@Tuleva.EE").build());

    assertThat(verifier.verify(statement, METHOD, PATH, BODY))
        .isEqualTo(new StatedOperator(OPERATOR, OPERATOR_NAME, STATEMENT_ID));
  }

  @Test
  void aStatementWithAnEmptyBodyMatchesARequestWithoutABody() {
    var statement =
        signedByTheDashboard(
            claims(NOW)
                .claim("method", "GET")
                .claim("body_sha256", TestOperatorStatements.sha256(new byte[0]))
                .build());

    assertThat(verifier.verify(statement, "GET", PATH, new byte[0]))
        .isEqualTo(new StatedOperator(OPERATOR, OPERATOR_NAME, STATEMENT_ID));
  }

  @Test
  void aStatementIssuedSecondsAheadOfOurClockIsAccepted() {
    var statement = signedByTheDashboard(claims(NOW.plusSeconds(5)).build());

    assertThat(verifier.verify(statement, METHOD, PATH, BODY))
        .isEqualTo(new StatedOperator(OPERATOR, OPERATOR_NAME, STATEMENT_ID));
  }

  @Test
  void aStatementForOnboardingServiceIsAcceptedWhenNoAudienceIsConfigured() {
    var defaultAudience =
        new OperatorStatementVerifier(
            new OperatorStatementProperties(
                Map.of(DASHBOARD_KEY_ID, TestOperatorStatements.DASHBOARD_PUBLIC_KEY),
                null,
                null,
                null),
            uses,
            Clock.fixed(NOW, UTC));
    var statement = signedByTheDashboard(claims(NOW).audience("onboarding-service").build());

    assertThat(defaultAudience.verify(statement, METHOD, PATH, BODY))
        .isEqualTo(new StatedOperator(OPERATOR, OPERATOR_NAME, STATEMENT_ID));
  }

  @Test
  void aStatementWithoutAnAudienceIsRefusedAsWrongAudience() {
    var statement = signedByTheDashboard(claims(NOW).audience((String) null).build());

    assertRefused(statement, WRONG_AUDIENCE);
  }

  @Test
  void aStatementMeantForAnotherServiceIsRefusedAsWrongAudience() {
    var statement = signedByTheDashboard(claims(NOW).audience("gateway").build());

    assertRefused(statement, WRONG_AUDIENCE);
  }

  @Test
  void aStatementMeantAlsoForAnotherServiceIsRefusedAsWrongAudience() {
    var statement =
        signedByTheDashboard(
            claims(NOW).audience(List.of("onboarding-service", "gateway")).build());

    assertRefused(statement, WRONG_AUDIENCE);
  }

  @Test
  void aStatementWithoutTheOperatorsNameIsRefusedAsMalformed() {
    var statement = signedByTheDashboard(claims(NOW).claim("name", null).build());

    assertRefused(statement, MALFORMED);
  }

  @Test
  void aStatementWithABlankOperatorNameIsRefusedAsMalformed() {
    var statement = signedByTheDashboard(claims(NOW).claim("name", " ").build());

    assertRefused(statement, MALFORMED);
  }

  @Test
  void aStatementThatIsNotASignedJwtIsRefusedAsMalformed() {
    assertRefused("not-a-jwt", MALFORMED);
  }

  @Test
  void aStatementNamingNoKeyIsRefusedAsUnknownKey() {
    var statement =
        signed(
            claims(NOW).build(),
            new JWSHeader.Builder(JWSAlgorithm.ES256).build(),
            TestOperatorStatements.DASHBOARD_KEY);

    assertRefused(statement, UNKNOWN_KEY);
  }

  @Test
  void aStatementNamingAKeyThatIsNotPinnedIsRefusedAsUnknownKey() {
    var statement = signed(claims(NOW).build(), header("someone-else"), anotherP256Key());

    assertRefused(statement, UNKNOWN_KEY);
  }

  @Test
  void everyStatementIsRefusedAsUnknownKeyWhenNoDashboardKeyIsConfigured() {
    var unconfigured =
        new OperatorStatementVerifier(
            new OperatorStatementProperties(null, null, null, null), uses, Clock.fixed(NOW, UTC));
    var statement = signedByTheDashboard(claims(NOW).build());

    assertThatThrownBy(() -> unconfigured.verify(statement, METHOD, PATH, BODY))
        .asInstanceOf(type(OperatorStatementRefusedException.class))
        .extracting(OperatorStatementRefusedException::refusal)
        .isEqualTo(UNKNOWN_KEY);
  }

  @Test
  void aStatementSignedWithAnotherKeyUnderThePinnedKeyIdIsRefusedAsBadSignature() {
    var statement = signed(claims(NOW).build(), header(DASHBOARD_KEY_ID), anotherP256Key());

    assertRefused(statement, BAD_SIGNATURE);
  }

  @Test
  void aStatementMacedWithASharedSecretUnderThePinnedKeyIdIsRefusedAsBadSignature()
      throws JOSEException {
    var statement =
        signed(
            claims(NOW).build(),
            new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(DASHBOARD_KEY_ID).build(),
            new MACSigner("a-shared-secret-of-at-least-thirty-two-bytes".getBytes(US_ASCII)));

    assertRefused(statement, BAD_SIGNATURE);
  }

  @Test
  void aStatementPastItsExpiryIsRefusedAsExpired() {
    var statement = signedByTheDashboard(claims(NOW.minusSeconds(120)).build());

    assertRefused(statement, EXPIRED);
  }

  @Test
  void aStatementExpiringBeforeItWasIssuedIsRefusedAsMalformed() {
    var statement =
        signedByTheDashboard(claims(NOW).expirationTime(Date.from(NOW.minusSeconds(1))).build());

    assertRefused(statement, MALFORMED);
  }

  @Test
  void aStatementExpiringTheMomentItIsIssuedIsRefusedAsMalformed() {
    var statement = signedByTheDashboard(claims(NOW).expirationTime(Date.from(NOW)).build());

    assertRefused(statement, MALFORMED);
  }

  @Test
  void aStatementLivingLongerThanSixtySecondsIsRefusedAsTooLongLived() {
    var statement =
        signedByTheDashboard(claims(NOW).expirationTime(Date.from(NOW.plusSeconds(61))).build());

    assertRefused(statement, TOO_LONG_LIVED);
  }

  @Test
  void aStatementIssuedFurtherAheadThanTheClockSkewIsRefusedAsIssuedInTheFuture() {
    var statement = signedByTheDashboard(claims(NOW.plusSeconds(30)).build());

    assertRefused(statement, ISSUED_IN_THE_FUTURE);
  }

  @Test
  void aStatementWithoutAnExpiryIsRefusedAsMalformed() {
    var statement = signedByTheDashboard(claims(NOW).expirationTime(null).build());

    assertRefused(statement, MALFORMED);
  }

  @Test
  void aStatementWithoutAJtiIsRefusedAsMalformed() {
    var statement = signedByTheDashboard(claims(NOW).jwtID(null).build());

    assertRefused(statement, MALFORMED);
  }

  @Test
  void aStatementForAnotherMethodIsRefusedAsMethodMismatch() {
    var statement = signedByTheDashboard(claims(NOW).claim("method", "GET").build());

    assertRefused(statement, METHOD_MISMATCH);
  }

  @Test
  void aStatementForAnotherPathIsRefusedAsPathMismatch() {
    var statement =
        signedByTheDashboard(
            claims(NOW).claim("path", "/admin/transaction-batches/7/discard").build());

    assertRefused(statement, PATH_MISMATCH);
  }

  @Test
  void aStatementForAnotherBodyIsRefusedAsBodyMismatch() {
    var statement =
        signedByTheDashboard(
            claims(NOW)
                .claim(
                    "body_sha256",
                    TestOperatorStatements.sha256(
                        "{\"batches\":[{\"id\":8,\"version\":3}]}".getBytes(US_ASCII)))
                .build());

    assertRefused(statement, BODY_MISMATCH);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"someone@example.com", "someone@nottuleva.ee", "a@b@tuleva.ee", "@tuleva.ee"})
  void aStatementForSomeoneWithoutATulevaAddressIsRefused(String subject) {
    var statement = signedByTheDashboard(claims(NOW).subject(subject).build());

    assertRefused(statement, NOT_A_TULEVA_ADDRESS);
  }

  @Test
  void aStatementWhoseJtiWasSpentBeforeIsRefusedAsReplayed() {
    var claims = claims(NOW).build();
    given(uses.firstUse(STATEMENT_ID)).willReturn(false);

    assertRefused(signedByTheDashboard(claims), REPLAYED);
  }

  @Test
  void aRefusedStatementDoesNotSpendItsJti() {
    var statement = signedByTheDashboard(claims(NOW).claim("method", "GET").build());

    assertRefused(statement, METHOD_MISMATCH);
    then(uses).should(never()).firstUse(anyString());
  }

  @Test
  void aDashboardKeyOffTheP256CurveIsRefusedAtStartup() {
    var p384Key = new ClassPathResource("oauth/test-client-public-key.pem");

    assertThatThrownBy(
            () ->
                new OperatorStatementVerifier(
                    new OperatorStatementProperties(
                        Map.of(DASHBOARD_KEY_ID, p384Key), null, null, null),
                    uses,
                    Clock.fixed(NOW, UTC)))
        .isInstanceOf(IllegalStateException.class);
  }

  private void assertRefused(String statement, OperatorStatementRefusal refusal) {
    assertThatThrownBy(() -> verifier.verify(statement, METHOD, PATH, BODY))
        .asInstanceOf(type(OperatorStatementRefusedException.class))
        .extracting(OperatorStatementRefusedException::refusal)
        .isEqualTo(refusal);
  }
}
