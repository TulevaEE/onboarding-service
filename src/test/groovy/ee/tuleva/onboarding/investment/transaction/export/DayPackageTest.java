package ee.tuleva.onboarding.investment.transaction.export;

import static ee.tuleva.onboarding.investment.transaction.export.SentLine.PER_EMAIL;
import static ee.tuleva.onboarding.investment.transaction.export.SentLine.PER_PACKAGE_BY_THE_DASHBOARD;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DayPackageTest {

  private static final LocalDate TRADE_DATE = LocalDate.parse("2026-11-02");
  private static final Instant MADE_AT = Instant.parse("2026-11-02T08:58:00Z");

  @Test
  void aFirstPackageWithoutADashboardVersion_isNotNamedInSlack() {
    assertThat(DayPackage.firstPackage(MADE_AT).line(TRADE_DATE)).isNull();
  }

  @Test
  void theDaysFirstPackage_isNamedByItsDashboardVersionOnly() {
    var dayPackage = new DayPackage(FileStamp.firstPackage(MADE_AT), 2L, Map.of());

    assertThat(dayPackage.line(TRADE_DATE)).isEqualTo("Trades 02.11 · version 2");
  }

  @Test
  void theDaysSecondPackage_isNamedByItsNumberAndDashboardVersion() {
    var dayPackage = new DayPackage(new FileStamp(MADE_AT, 2), 1L, Map.of());

    assertThat(dayPackage.line(TRADE_DATE)).isEqualTo("Trades 02.11 · package 2 · version 1");
  }

  @Test
  void aSecondPackageWithoutADashboardVersion_isNamedByItsNumber() {
    var dayPackage = new DayPackage(new FileStamp(MADE_AT, 2), null, Map.of());

    assertThat(dayPackage.line(TRADE_DATE)).isEqualTo("Trades 02.11 · package 2");
  }

  @Test
  void aPackageTheDashboardConfirmed_leavesTheSentLineToTheDashboardsOnePerPackage() {
    var dayPackage = new DayPackage(FileStamp.firstPackage(MADE_AT), 2L, Map.of());

    assertThat(dayPackage.sentLine()).isEqualTo(PER_PACKAGE_BY_THE_DASHBOARD);
  }

  @Test
  void aPackageSentWithTheToken_postsASentLineForEachEmail() {
    assertThat(DayPackage.firstPackage(MADE_AT).sentLine()).isEqualTo(PER_EMAIL);
  }
}
