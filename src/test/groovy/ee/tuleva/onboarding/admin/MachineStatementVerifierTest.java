package ee.tuleva.onboarding.admin;

import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.BAD_SIGNATURE;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.KEY_NOT_FOR_THIS_PATH;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.MALFORMED;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.REPLAYED;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.AUDIENCE;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.DASHBOARD_KEY_ID;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.DASHBOARD_PUBLIC_KEY;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.MACHINE_ACTOR;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.MACHINE_KEY_ID;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.MACHINE_PATH;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.MACHINE_PUBLIC_KEY;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.METHOD;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.STATEMENT_ID;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.anotherP256Key;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.header;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.machineClaims;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.pinningTheDashboardAndMachineKeys;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.signed;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.signedByTheMachine;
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

import ee.tuleva.onboarding.admin.OperatorStatementProperties.MachineKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MachineStatementVerifierTest {

  private static final Instant NOW = Instant.parse("2026-12-05T09:30:00Z");
  private static final byte[] BODY = "{\"kind\":\"POSITION_LIMIT\"}".getBytes(US_ASCII);

  private final JdbcOperatorStatementUses uses = mock(JdbcOperatorStatementUses.class);
  private final OperatorStatementVerifier verifier =
      new OperatorStatementVerifier(
          pinningTheDashboardAndMachineKeys(), uses, Clock.fixed(NOW, UTC));

  @BeforeEach
  void everyStatementIsAFirstUse() {
    given(uses.firstUse(anyString())).willReturn(true);
  }

  @Test
  void aStatementSignedWithAPinnedMachineKeyNamesTheKeyAndTheActingMachine() {
    var statement = signedByTheMachine(machineClaims(NOW, BODY).build());

    assertThat(verifier.verify(statement, METHOD, MACHINE_PATH, BODY))
        .isEqualTo(new StatedMachine(MACHINE_KEY_ID, MACHINE_ACTOR, STATEMENT_ID));
  }

  @Test
  void anAcceptedMachineStatementSpendsItsJti() {
    verifier.verify(
        signedByTheMachine(machineClaims(NOW, BODY).build()), METHOD, MACHINE_PATH, BODY);

    then(uses).should().firstUse(STATEMENT_ID);
  }

  @Test
  void aMachineKeyUsedOnAnotherAdminPathIsRefusedWithoutSpendingTheJti() {
    var otherPath = "/admin/transaction-batches/send";
    var statement = signedByTheMachine(machineClaims(NOW, BODY).claim("path", otherPath).build());

    assertRefused(statement, otherPath, KEY_NOT_FOR_THIS_PATH);
    then(uses).should(never()).firstUse(anyString());
  }

  @Test
  void aMachineStatementWithoutAnActorIsRefusedAsMalformed() {
    var statement = signedByTheMachine(machineClaims(NOW, BODY).subject(" ").build());

    assertRefused(statement, MACHINE_PATH, MALFORMED);
  }

  @Test
  void aMachineStatementSignedWithAnotherKeyIsRefusedAsBadSignature() {
    var statement =
        signed(machineClaims(NOW, BODY).build(), header(MACHINE_KEY_ID), anotherP256Key());

    assertRefused(statement, MACHINE_PATH, BAD_SIGNATURE);
  }

  @Test
  void aReplayedMachineStatementIsRefused() {
    given(uses.firstUse(STATEMENT_ID)).willReturn(false);
    var statement = signedByTheMachine(machineClaims(NOW, BODY).build());

    assertRefused(statement, MACHINE_PATH, REPLAYED);
  }

  @Test
  void aKeyIdPinnedBothForOperatorsAndForAMachineIsRefusedAtStartup() {
    var properties =
        new OperatorStatementProperties(
            Map.of(DASHBOARD_KEY_ID, DASHBOARD_PUBLIC_KEY),
            Map.of(DASHBOARD_KEY_ID, new MachineKey(MACHINE_PUBLIC_KEY, MACHINE_PATH)),
            AUDIENCE,
            null);

    assertThatThrownBy(() -> new OperatorStatementVerifier(properties, uses, Clock.fixed(NOW, UTC)))
        .isInstanceOf(IllegalStateException.class);
  }

  private void assertRefused(String statement, String path, OperatorStatementRefusal refusal) {
    assertThatThrownBy(() -> verifier.verify(statement, METHOD, path, BODY))
        .asInstanceOf(type(OperatorStatementRefusedException.class))
        .extracting(OperatorStatementRefusedException::refusal)
        .isEqualTo(refusal);
  }
}
