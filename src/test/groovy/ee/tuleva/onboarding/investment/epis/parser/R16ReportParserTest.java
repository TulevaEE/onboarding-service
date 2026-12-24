package ee.tuleva.onboarding.investment.epis.parser;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.YearMonth;
import java.util.Map;
import org.junit.jupiter.api.Test;

class R16ReportParserTest {

  private final R16ReportParser parser = new R16ReportParser(new EpisCsvParser());

  @Test
  void parsesUnitCountsAndPaymentMonthPerFundMappedByIsin() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;                       Fondimaksed;;                       Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;1000,000;800,00;5000,000;4000,00;EUR
        EE3600109443;0,70;200,000;140,00;0;0;EUR
        """;

    Map<String, R16ParsedFlow> result = parser.parse(csv);

    assertThat(result).containsOnlyKeys("TUK75", "TUK00");
    R16ParsedFlow tuk75 = result.get("TUK75");
    assertThat(tuk75.fund()).isEqualTo(TUK75);
    assertThat(tuk75.fondimaksedUnits()).isEqualByComparingTo("1000.000");
    assertThat(tuk75.uhekordsedUnits()).isEqualByComparingTo("5000.000");
    assertThat(tuk75.paymentMonth()).isEqualTo(YearMonth.of(2026, 6));
    R16ParsedFlow tuk00 = result.get("TUK00");
    assertThat(tuk00.fund()).isEqualTo(TUK00);
    assertThat(tuk00.fondimaksedUnits()).isEqualByComparingTo("200.000");
    assertThat(tuk00.uhekordsedUnits()).isEqualByComparingTo("0");
    assertThat(tuk00.paymentMonth()).isEqualTo(YearMonth.of(2026, 6));
  }

  @Test
  void mapsFundByDisplayNameWhenVaartpaberIsNotIsin() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        Tuleva III Samba Pensionifond;0,90;300,000;270,00;100,000;90,00;EUR
        """;

    Map<String, R16ParsedFlow> result = parser.parse(csv);

    assertThat(result).containsOnlyKeys("TUV100");
    assertThat(result.get("TUV100").fund()).isEqualTo(TUV100);
    assertThat(result.get("TUV100").fondimaksedUnits()).isEqualByComparingTo("300.000");
  }

  @Test
  void throwsWhenKuuHeaderRowMissing() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;1000,000;800,00;5000,000;4000,00;EUR
        """;

    assertThatThrownBy(() -> parser.parse(csv)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAKuuMonthThatDoesNotExist() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 13;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;1000,000;800,00;5000,000;4000,00;EUR
        """;

    assertThatThrownBy(() -> parser.parse(csv)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void skipsRowsWithUnknownSecurity() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        XX0000000000;0,80;1000,000;800,00;5000,000;4000,00;EUR
        """;

    Map<String, R16ParsedFlow> result = parser.parse(csv);

    assertThat(result).isEmpty();
  }

  @Test
  void keepsFundsWithZeroUnits() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;0;0;0;0;EUR
        """;

    Map<String, R16ParsedFlow> result = parser.parse(csv);

    assertThat(result.get("TUK75").fondimaksedUnits()).isEqualByComparingTo("0");
    assertThat(result.get("TUK75").uhekordsedUnits()).isEqualByComparingTo("0");
  }

  @Test
  void accumulatesUnitsAcrossMultipleRowsForSameFund() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;100,000;80,00;0;0;EUR
        EE3600109435;0,80;50,000;40,00;0;0;EUR
        """;

    Map<String, R16ParsedFlow> result = parser.parse(csv);

    assertThat(result.get("TUK75").fondimaksedUnits()).isEqualByComparingTo("150.000");
  }

  @Test
  void doesNotMisinterpretCommaDecimalUnitsThatMatchThousandsGroupingShape() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;123,456;800,00;0;0;EUR
        """;

    Map<String, R16ParsedFlow> result = parser.parse(csv);

    assertThat(result.get("TUK75").fondimaksedUnits()).isEqualByComparingTo("123.456");
  }

  @Test
  void throwsWhenUnitsExceedHundredMillion() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;150000000,000;800,00;0;0;EUR
        """;

    assertThatThrownBy(() -> parser.parse(csv)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parsesRealTwoRowGroupedHeaderWithSpacePaddedGroupCells() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 07;;;;;;
        Väärtpaber;Jooksev NAV;                       Fondimaksed;;                       Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        Tuleva III Samba Pensionifond;1,4153;7892,021;11169,58;123,456;278,73;EUR
        """;

    Map<String, R16ParsedFlow> result = parser.parse(csv);

    assertThat(result).containsOnlyKeys("TUV100");
    R16ParsedFlow tuv100 = result.get("TUV100");
    assertThat(tuv100.fondimaksedUnits()).isEqualByComparingTo("7892.021");
    assertThat(tuv100.uhekordsedUnits()).isEqualByComparingTo("123.456");
    assertThat(tuv100.paymentMonth()).isEqualTo(YearMonth.of(2026, 7));
  }

  @Test
  void throwsWhenFondimaksedUnitsBlankOnResolvedFundRow() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;;800,00;5000,000;4000,00;EUR
        """;

    assertThatThrownBy(() -> parser.parse(csv)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void throwsWhenUhekordsedUnitsBlankOnResolvedFundRow() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;1000,000;800,00;;4000,00;EUR
        """;

    assertThatThrownBy(() -> parser.parse(csv)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void skipsUnresolvedFundRowWithoutRequiringUnits() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        XX0000000000;0,80;;;;;EUR
        """;

    Map<String, R16ParsedFlow> result = parser.parse(csv);

    assertThat(result).isEmpty();
  }

  @Test
  void readsUnitsBelowAThousandInThePeriodDecimalFormat_asUnitsNotThousands() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0.80;523.117;418.49;100.250;80.20;EUR
        """;

    R16ParsedFlow tuk75 = parser.parse(csv).get("TUK75");

    assertThat(tuk75.fondimaksedUnits()).isEqualByComparingTo("523.117");
    assertThat(tuk75.uhekordsedUnits()).isEqualByComparingTo("100.250");
  }

  @Test
  void refusesAReportWhoseUnitsUseTheOtherSeparatorThanItsNav_insteadOfReadingThousands() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 06;;;;;;
        Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;523.117;0;0;0;EUR
        """;

    assertThatThrownBy(() -> parser.parse(csv)).isInstanceOf(IllegalArgumentException.class);
  }
}
