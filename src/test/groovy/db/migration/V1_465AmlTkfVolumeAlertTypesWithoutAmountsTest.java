package db.migration;

import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.testsupport.H2MigrationSnapshot;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class V1_465AmlTkfVolumeAlertTypesWithoutAmountsTest {

  private static final String JUST_BEFORE_THE_RENAME = "1.464?";
  private static final String THE_RENAME = "1.465";

  private static H2MigrationSnapshot justBeforeTheRename;

  private SingleConnectionDataSource dataSource;
  private JdbcClient jdbcClient;

  @BeforeAll
  static void migrateOnceUpToJustBeforeTheRename() {
    justBeforeTheRename =
        H2MigrationSnapshot.migratedTo("tkfvolumealerttypes", JUST_BEFORE_THE_RENAME);
  }

  @BeforeEach
  void restoreTheDatabaseAsItWasJustBeforeTheRename() {
    dataSource = justBeforeTheRename.restore();
    jdbcClient = JdbcClient.create(dataSource);
  }

  @AfterEach
  void dropTheDatabase() {
    H2MigrationSnapshot.drop(dataSource);
  }

  @ParameterizedTest
  @CsvSource({
    "TKF_VOLUME_7K_NEW_CLIENT, TKF_VOLUME_NEW_CLIENT",
    "TKF_VOLUME_8K_EXISTING_CLIENT, TKF_VOLUME_EXISTING_CLIENT",
    "TKF_VOLUME_9K_YEARLY, TKF_VOLUME_YEARLY"
  })
  void anAlertTypeLosesTheAmountInItsName(String withAmount, String withoutAmount) {
    givenAlert(withAmount);

    migrateToTheRename();

    assertThat(alertTypes()).containsExactly(withoutAmount);
  }

  @Test
  void theThreeTypesOfOnePersonStayThreeAlerts() {
    givenAlert("TKF_VOLUME_7K_NEW_CLIENT");
    givenAlert("TKF_VOLUME_8K_EXISTING_CLIENT");
    givenAlert("TKF_VOLUME_9K_YEARLY");

    migrateToTheRename();

    assertThat(alertTypes())
        .containsExactly(
            "TKF_VOLUME_NEW_CLIENT", "TKF_VOLUME_EXISTING_CLIENT", "TKF_VOLUME_YEARLY");
  }

  @ParameterizedTest
  @ValueSource(strings = {"TKFXVOLUMEX7KXNEWXCLIENT", "OTHER_TKF_VOLUME_7K_NEW_CLIENT"})
  void anyOtherTypeIsLeftAsItIs(String other) {
    givenAlert(other);

    migrateToTheRename();

    assertThat(alertTypes()).containsExactly(other);
  }

  private void givenAlert(String alertType) {
    jdbcClient
        .sql(
            """
            INSERT INTO aml_tkf_volume_alert (personal_id, alert_type, direction, window_key)
            VALUES ('38888888888', :alertType, 'IN', '2026-06')
            """)
        .param("alertType", alertType)
        .update();
  }

  private List<String> alertTypes() {
    return jdbcClient
        .sql("SELECT alert_type FROM aml_tkf_volume_alert ORDER BY id")
        .query(String.class)
        .list();
  }

  private void migrateToTheRename() {
    H2MigrationSnapshot.migrate(dataSource, THE_RENAME);
  }
}
