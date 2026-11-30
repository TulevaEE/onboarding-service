package ee.tuleva.onboarding.investment.epis.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EpisCsvParserTest {

  private final EpisCsvParser parser = new EpisCsvParser();

  @Test
  void parsesEstonianFormatWithSemicolonDelimiter() {
    String csv =
        """
        Tehingu liik;ISIN;Osakuid;Summa
        SUB;EE3600109435;100,500;1500,00
        """;

    EpisCsv result = parser.parse(csv, "Tehingu liik");

    assertThat(result.rows()).hasSize(1);
    Map<String, String> row = result.rows().getFirst();
    assertThat(EpisCsvParser.findValue(row, "tehingu liik")).isEqualTo("SUB");
    assertThat(EpisCsvParser.findValue(row, "isin")).isEqualTo("EE3600109435");
    assertThat(EpisCsvParser.findValue(row, "osakuid")).isEqualTo("100,500");
  }

  @Test
  void parsesEnglishFormatWithCommaDelimiter() {
    String csv =
        """
        Tehingu liik,ISIN,Osakuid,Summa
        SUB,EE3600109435,100.500,1500.00
        """;

    EpisCsv result = parser.parse(csv, "Tehingu liik");

    assertThat(result.rows()).hasSize(1);
    Map<String, String> row = result.rows().getFirst();
    assertThat(EpisCsvParser.findValue(row, "osakuid")).isEqualTo("100.500");
    assertThat(EpisCsvParser.findValue(row, "summa")).isEqualTo("1500.00");
  }

  @Test
  void findsHeaderRowDynamicallyAndKeepsPreHeaderLines() {
    String csv =
        """
        Raport;R45;;
        Tehtud;12.06.2026;;
        ;;;
        Tehingu liik;ISIN;Osakuid;Summa
        SUB;EE3600109435;0;1500,00
        """;

    EpisCsv result = parser.parse(csv, "Tehingu liik");

    assertThat(result.preHeaderLines())
        .containsExactly("Raport;R45;;", "Tehtud;12.06.2026;;", ";;;");
    assertThat(result.rows()).hasSize(1);
  }

  @Test
  void matchesHeaderMarkerIgnoringCaseAndWhitespace() {
    String csv =
        """
        TEHINGU  LIIK;ISIN
        SUB;EE3600109435
        """;

    EpisCsv result = parser.parse(csv, "Tehingu liik");

    assertThat(result.rows()).hasSize(1);
  }

  @Test
  void skipsBlankDataRows() {
    String csv =
        """
        Tehingu liik;ISIN
        SUB;EE3600109435
        ;
        RED;EE3600109443
        """;

    EpisCsv result = parser.parse(csv, "Tehingu liik");

    assertThat(result.rows()).hasSize(2);
  }

  @Test
  void supportsQuotedFieldsContainingDelimiter() {
    String csv =
        """
        Väärtpaber,Osakud
        "Tuleva Maailma Aktsiate Pensionifond, EE3600109435",100.5
        """;

    EpisCsv result = parser.parse(csv, "Väärtpaber");

    assertThat(EpisCsvParser.findValue(result.rows().getFirst(), "väärtpaber"))
        .isEqualTo("Tuleva Maailma Aktsiate Pensionifond, EE3600109435");
  }

  @Test
  void combinesGroupedTwoRowHeaderWhenHeaderRowCountIsTwo() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 07;;;;;;
        Väärtpaber;Jooksev NAV;                       Fondimaksed;;                       Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        Tuleva III Samba Pensionifond;1,4153;7892,021;11169,58;123,456;278,73;EUR
        """;

    EpisCsv result = parser.parse(csv, "Väärtpaber", 2);

    assertThat(result.rows()).hasSize(1);
    Map<String, String> row = result.rows().getFirst();
    assertThat(EpisCsvParser.findValue(row, "väärtpaber"))
        .isEqualTo("Tuleva III Samba Pensionifond");
    assertThat(EpisCsvParser.findValue(row, "jooksev nav")).isEqualTo("1,4153");
    assertThat(EpisCsvParser.findValue(row, "fondimaksed osakud")).isEqualTo("7892,021");
    assertThat(EpisCsvParser.findValue(row, "fondimaksed summa")).isEqualTo("11169,58");
    assertThat(EpisCsvParser.findValue(row, "ühekordsed maksed osakud")).isEqualTo("123,456");
    assertThat(EpisCsvParser.findValue(row, "ühekordsed maksed summa")).isEqualTo("278,73");
    assertThat(EpisCsvParser.findValue(row, "valuuta")).isEqualTo("EUR");
  }

  @Test
  void twoRowHeaderModeKeepsPreHeaderLines() {
    String csv =
        """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: 2026 07;;;;;;
        Väärtpaber;Jooksev NAV;                       Fondimaksed;;                       Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        Tuleva III Samba Pensionifond;1,4153;7892,021;11169,58;123,456;278,73;EUR
        """;

    EpisCsv result = parser.parse(csv, "Väärtpaber", 2);

    assertThat(result.preHeaderLines())
        .containsExactly("Fondivalitseja: Tuleva Fondid AS;;;;;;", "Kuu: 2026 07;;;;;;");
  }

  @Test
  void singleHeaderRowModeIsUnaffectedByThreeArgOverload() {
    String csv =
        """
        Tehingu liik;ISIN;Osakuid;Summa
        SUB;EE3600109435;100,500;1500,00
        """;

    EpisCsv result = parser.parse(csv, "Tehingu liik", 1);

    assertThat(result.rows()).hasSize(1);
    assertThat(EpisCsvParser.findValue(result.rows().getFirst(), "osakuid")).isEqualTo("100,500");
  }

  @Test
  void throwsWhenHeaderRowCountIsUnsupported() {
    String csv =
        """
        Tehingu liik;ISIN
        SUB;EE3600109435
        """;

    assertThatThrownBy(() -> parser.parse(csv, "Tehingu liik", 3))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("headerRowCount=3");
  }

  @Test
  void combinedHeaderFallsBackToGroupLabelWhenSubRowHasFewerColumnsThanGroupRow() {
    String csv =
        """
        Väärtpaber;Jooksev NAV;Fondimaksed;Valuuta
        ;;Osakud
        Tuleva III Samba Pensionifond;1,4153;100,000;EUR
        """;

    EpisCsv result = parser.parse(csv, "Väärtpaber", 2);

    Map<String, String> row = result.rows().getFirst();
    assertThat(EpisCsvParser.findValue(row, "väärtpaber"))
        .isEqualTo("Tuleva III Samba Pensionifond");
    assertThat(EpisCsvParser.findValue(row, "fondimaksed osakud")).isEqualTo("100,000");
    assertThat(EpisCsvParser.findValue(row, "valuuta")).isEqualTo("EUR");
  }

  @Test
  void combinedHeaderCarriesLastGroupIntoTrailingColumnWhenGroupRowHasFewerColumnsThanSubRow() {
    String csv =
        """
        Väärtpaber;Jooksev NAV;Valuuta
        ;;;
        Tuleva III Samba Pensionifond;1,4153;EUR;
        """;

    EpisCsv result = parser.parse(csv, "Väärtpaber", 2);

    Map<String, String> row = result.rows().getFirst();
    assertThat(EpisCsvParser.findValue(row, "väärtpaber"))
        .isEqualTo("Tuleva III Samba Pensionifond");
    assertThat(EpisCsvParser.findValue(row, "jooksev nav")).isEqualTo("1,4153");
    assertThat(EpisCsvParser.findValue(row, "valuuta")).isEqualTo("EUR");
  }

  @Test
  void combinedHeaderUsesSubLabelAloneWhenFirstColumnHasNoGroupLabelAtAll() {
    String csv =
        """
        ;Väärtpaber
        Positsioon;Osakud
        Tuleva III Samba Pensionifond;100,000
        """;

    EpisCsv result = parser.parse(csv, "Väärtpaber", 2);

    Map<String, String> row = result.rows().getFirst();
    assertThat(EpisCsvParser.findValue(row, "positsioon"))
        .isEqualTo("Tuleva III Samba Pensionifond");
    assertThat(EpisCsvParser.findValue(row, "väärtpaber osakud")).isEqualTo("100,000");
  }

  @Test
  void refusesAKeywordThatMatchesMoreThanOneHeader() {
    String csv =
        """
        Väärtpaber;Summa (teenustasuga);Summa (PF valitseja)
        Tuleva III Samba Pensionifond;80,00;999,00
        """;

    Map<String, String> row = parser.parse(csv, "Väärtpaber").rows().getFirst();

    assertThatThrownBy(() -> EpisCsvParser.findValue(row, "summa"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resolvesTheColumnWhenExactlyOneHeaderMatchesByContains() {
    String csv =
        """
        Väärtpaber;Summa (teenustasuga)
        Tuleva III Samba Pensionifond;80,00
        """;

    Map<String, String> row = parser.parse(csv, "Väärtpaber").rows().getFirst();

    assertThat(EpisCsvParser.findValue(row, "summa")).isEqualTo("80,00");
  }

  @Test
  void prefersTheExactHeaderOverTwoOthersThatMerelyContainTheKeyword() {
    String csv =
        """
        Väärtpaber;Summa (teenustasuga);Summa;Summa (PF valitseja)
        Tuleva III Samba Pensionifond;80,00;70,00;999,00
        """;

    Map<String, String> row = parser.parse(csv, "Väärtpaber").rows().getFirst();

    assertThat(EpisCsvParser.findValue(row, "summa")).isEqualTo("70,00");
  }

  @Test
  void refusesAnAmbiguousKeywordRatherThanFallingThroughToTheNextAlias() {
    String csv =
        """
        Väärtpaber;Summa (teenustasuga);Summa (PF valitseja);Osakuid
        Tuleva III Samba Pensionifond;80,00;999,00;100,000
        """;

    Map<String, String> row = parser.parse(csv, "Väärtpaber").rows().getFirst();

    assertThatThrownBy(() -> EpisCsvParser.findValue(row, "summa", "osakuid"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void throwsWhenHeaderMarkerNotFoundInFirstTenRows() {
    String csv =
        """
        a;b
        c;d
        """;

    assertThatThrownBy(() -> parser.parse(csv, "Tehingu liik"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @CsvSource({
    "'0,80|1500,00', '1.234,56', 1234.56",
    "'0,80', '12.345', 12345",
    "'0.80', '12.345', 12.345",
    "'0.80', '1,234.56', 1234.56",
    "'0,80', '100,000', 100.000",
    "'0.80', '100,000', 100000",
    "'0,80', '150000000,000', 150000000.000",
    "'1500,00', '1,5', 1.5",
    "'1500,00', '10 000,50', 10000.50",
    "'1.234.567', '1.234.567', 1234567",
    "'1,234,567', '1,234,567', 1234567",
    "'1234.56', '1234.56', 1234.56",
    "'523.117', '523.117', 523.117",
    "'523,117', '523,117', 523.117",
    "'0,5', '-1.234,5', -1234.5",
    "'5%', '5%', 5",
    "'0', '0', 0",
    "'1.234,56', '523.117', 523117",
    "'1,234.56', '523,117', 523117",
    "'0.800', '523,117', 523117",
    "'12.34,5|0,80', '1,5', 1.5",
    "'1.2.3|0.80', '0.80', 0.80"
  })
  void readsTheDecimalSeparatorFromTheReportsOwnNumbers(
      String reportNumbers, String value, String expected) {
    EpisNumberFormat format = EpisNumberFormat.of(List.of(reportNumbers.split("\\|")));

    assertThat(format.parse(value)).isEqualByComparingTo(expected);
  }

  @Test
  void readsALoneSeparatorAsTheDecimalOne_whenNoNumberShowsGrouping() {
    EpisNumberFormat format = EpisNumberFormat.of(List.of("523.117", "240", "20271.143"));

    assertThat(format.parse("523.117")).isEqualByComparingTo("523.117");
  }

  @Test
  void ignoresDatesWhenReadingTheNumberFormat() {
    EpisNumberFormat format = EpisNumberFormat.of(List.of("24.11.2026", "523,117"));

    assertThat(format.parse("523,117")).isEqualByComparingTo("523.117");
  }

  @Test
  void refusesAReportWhoseNumbersUseBothSeparatorsAsDecimals() {
    assertThatThrownBy(() -> EpisNumberFormat.of(List.of("0,80", "1500.00")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAReportWhoseNumbersUseOneSeparatorAsDecimalAndAsGrouping() {
    assertThatThrownBy(() -> EpisNumberFormat.of(List.of("1.234.567", "0.80")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAReportWhoseNumbersGroupWithBothSeparators() {
    assertThatThrownBy(() -> EpisNumberFormat.of(List.of("1.234.567", "1,234,567")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAReportWhoseNumbersCannotTellWhichSeparatorIsTheDecimalOne() {
    assertThatThrownBy(() -> EpisNumberFormat.of(List.of("523.117", "240,000")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesANumberWithASeparatorTheReportsOtherNumbersDoNotShow() {
    EpisNumberFormat format = EpisNumberFormat.of(List.of("240"));

    assertThatThrownBy(() -> format.parse("1.5")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parseReturnsNullForAMissingOrBlankValue() {
    EpisNumberFormat format = EpisNumberFormat.of(List.of("0.80"));

    assertThat(format.parse(null)).isNull();
    assertThat(format.parse("")).isNull();
    assertThat(format.parse("   ")).isNull();
  }

  @ParameterizedTest
  @CsvSource({"abc", "1.2.3", "-", "N/A", "'1,2,3'", "'1.234,5'"})
  void parseThrowsOnUnparseableValue(String input) {
    EpisNumberFormat format = EpisNumberFormat.of(List.of("0.80"));

    assertThatThrownBy(() -> format.parse(input)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void readsTheNumberFormatFromTheDataRows() {
    String csv =
        """
        Tehingu liik;Osakuid;Summa;Täitmise kuupäev
        RED;523.117;0;15.06.2026
        SUB;0;418.49;15.06.2026
        """;

    EpisCsv result = parser.parse(csv, "Tehingu liik");

    assertThat(result.numberFormat().parse("523.117")).isEqualByComparingTo("523.117");
  }

  @Test
  void hasColumnFindsAHeaderByKeyword() {
    String csv =
        """
        Tehingu liik;ISIN;Täitmise kuupäev
        SUB;EE3600109435;15.06.2026
        """;

    EpisCsv result = parser.parse(csv, "Tehingu liik");

    assertThat(result.hasColumn("Täitmise kuupäev")).isTrue();
    assertThat(result.hasColumn("NAV")).isFalse();
  }
}
