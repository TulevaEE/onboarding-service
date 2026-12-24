package ee.tuleva.onboarding.investment.epis.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ee.tuleva.onboarding.investment.epis.R45Result;
import ee.tuleva.onboarding.investment.epis.R45TransactionType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;

class R45ReportParserTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 6, 12);

  private final R45ReportParser parser = new R45ReportParser(new EpisCsvParser());

  @Test
  void readsTheTehtudDateOfAReportMadeToday() {
    String csv =
        """
        Tehtud: 11.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        """;

    assertThat(parser.tehtudDateOn(csv, LocalDate.of(2026, 6, 11)))
        .isEqualTo(LocalDate.of(2026, 6, 11));
  }

  @Test
  void refusesTheTehtudDateOfAReportMadeOnAnotherDay() {
    String csv =
        """
        Tehtud: 10.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        """;

    assertThatThrownBy(() -> parser.tehtudDateOn(csv, LocalDate.of(2026, 6, 11)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aggregatesInflowsAndOutflowsPerFundUsingSumma() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        ;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;15.06.2026
        RED;EE3600109435;0.80000;0;500.00;15.06.2026
        SUB;EE3600109443;0.70000;0;200.00;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertThat(result.fundResults()).containsOnlyKeys("TUK75", "TUK00");
    assertResult(result.fundResults().get("TUK75"), "1500.00", "500.00", "1000.00");
    assertResult(result.fundResults().get("TUK00"), "200.00", "0", "200.00");
    assertThat(result.unvaluedRows()).isEmpty();
  }

  @Test
  void usesAbsoluteUnitsTimesRowNavWhenSummaIsZero() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600109443;0.70000;-1000.000;0;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK00"), "0", "700.00", "-700.00");
  }

  @Test
  void usesCallerSuppliedFallbackNavWhenRowNavIsZero() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600109443;0;1000.000;0;15.06.2026
        """;

    R45ParseResult result =
        parser.parse(csv, TODAY, Map.of("EE3600109443", new BigDecimal("0.65")));

    assertResult(result.fundResults().get("TUK00"), "0", "650.00", "-650.00");
  }

  @Test
  void usesNavFromAnotherRowOfSameIsinWhenFallbackMissing() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109443;0.70000;0;200.00;15.06.2026
        RED;EE3600109443;0;1000.000;0;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK00"), "200.00", "700.000", "-500.000");
  }

  @Test
  void recordsUnvaluedRowAndZeroFundEntryWhenNoNavAvailable() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600109435;0;1000.000;0;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK75"), "0", "0", "0");
    assertThat(result.unvaluedRows())
        .usingRecursiveFieldByFieldElementComparator(comparingBigDecimals())
        .containsExactly(
            new R45UnvaluedRow(
                "TUK75", R45TransactionType.RED, new BigDecimal("1000.000"), "EE3600109435"));
  }

  @Test
  void skipsSwsRowsWithZeroSummaAndZeroUnits() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SWS;EE3600109435;0.80000;0;0;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertThat(result.fundResults()).isEmpty();
    assertThat(result.unvaluedRows()).isEmpty();
  }

  @Test
  void skipsRowsWithSettlementDateBeforeToday() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;11.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertThat(result.fundResults()).isEmpty();
  }

  @Test
  void keepsRowsWithSettlementDateTodayOrLater() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;12.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK75"), "1500.00", "0", "1500.00");
  }

  @Test
  void warnsWhenRowHasResolvableTypeCodeButBlankIsin() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;;0.80000;0;1500.00;15.06.2026
        """;

    var logAppender = new ListAppender<ILoggingEvent>();
    var logger = (Logger) LoggerFactory.getLogger(R45ReportParser.class);
    logAppender.start();
    logger.addAppender(logAppender);

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    logger.detachAppender(logAppender);

    assertThat(result.fundResults()).isEmpty();
    assertThat(logAppender.list)
        .filteredOn(event -> event.getLevel() == Level.WARN)
        .anyMatch(event -> event.getFormattedMessage().contains("reason=missingIsin"))
        .anyMatch(event -> event.getFormattedMessage().contains("typeCode=SUB"));
  }

  @Test
  void recordsRowsWithUnknownIsinOrUnknownTransactionType() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;XX0000000000;0.80000;0;1500.00;15.06.2026
        XXX;EE3600109435;0.80000;0;1500.00;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertThat(result.unknownRows())
        .containsExactly(
            new R45UnknownRow("SUB", "XX0000000000", null),
            new R45UnknownRow("XXX", "EE3600109435", "TUK75"));
    assertResult(result.fundResults().get("TUK75"), "0", "0", "0");
  }

  @Test
  void throwsWhenSummaExceedsHundredMillion() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;150000000.00;15.06.2026
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void throwsWhenUnitsExceedHundredMillion() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;150000000.000;0;15.06.2026
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void throwsWhenTehtudDateIsNotToday() {
    String csv =
        """
        Tehtud: 11.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;15.06.2026
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void skipsNonTehtudPreHeaderLinesBeforeMarker() {
    String csv =
        """
        Fondi aruanne;;;;;
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK75"), "1500.00", "0", "1500.00");
  }

  @Test
  void throwsWhenTehtudMarkerMissing() {
    String csv =
        """
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;15.06.2026
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parsesEnglishFormatReport() {
    String csv =
        """
        Tehtud: 12.06.2026
        Tehingu liik,ISIN,NAV,Osakuid,Summa,Täitmise kuupäev
        SUB,EE3600109435,0.80000,0,1500.00,15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK75"), "1500.00", "0", "1500.00");
  }

  @Test
  void throwsWhenOsakuidBlankOnFlowRow() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;;1500.00;15.06.2026
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void throwsWhenSummaBlankOnFlowRow() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600109435;0.80000;100.000;;15.06.2026
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void treatsBlankNavAsUnvaluedRowNotZero() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600109435;;1000.000;0;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK75"), "0", "0", "0");
    assertThat(result.unvaluedRows())
        .usingRecursiveFieldByFieldElementComparator(comparingBigDecimals())
        .containsExactly(
            new R45UnvaluedRow(
                "TUK75", R45TransactionType.RED, new BigDecimal("1000.000"), "EE3600109435"));
  }

  @Test
  void skipsJunkRowWithBlankTypeAndBlankNumbersWithoutThrowing() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        ;;;;;15.06.2026
        SUB;EE3600109435;0.80000;0;1500.00;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK75"), "1500.00", "0", "1500.00");
  }

  private static void assertResult(R45Result result, String inflow, String outflow, String net) {
    assertThat(result.inflowEur()).isEqualByComparingTo(inflow);
    assertThat(result.outflowEur()).isEqualByComparingTo(outflow);
    assertThat(result.netEur()).isEqualByComparingTo(net);
  }

  private static org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration
      comparingBigDecimals() {
    var configuration =
        new org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration();
    configuration.registerComparatorForType(BigDecimal::compareTo, BigDecimal.class);
    return configuration;
  }

  @Test
  void readsTheRealTenColumnReportInThePeriodDecimalFormat() {
    String csv =
        """
        Raport:;R45 Korralduste agregeeritud raport;;;;;;;;
        Tehtud:;12.06.2026 09:32:36;;;;;;;;
        Fondivalitseja:;Tuleva Fondid AS;;;;;;;;
        Väärtustamise periood:;11.06.2026 - 15.06.2026;;;;;;;;
        Tehingu liik;ISIN;Tehingu staatus;Vastuvõtmise kuupäev;Väärtustamise kuupäev;Täitmise kuupäev;NAV;Osakuid;Summa;Väärtpaber
        RED;EE3600109435;A;11.06.2026;11.06.2026;15.06.2026;;240;0;Tuleva Maailma Aktsiate Pensionifond
        RED;EE3600109435;A;12.06.2026;12.06.2026;16.06.2026;;523.117;0;Tuleva Maailma Aktsiate Pensionifond
        SUB;EE3600109435;A;11.06.2026;11.06.2026;12.06.2026;;0;1520.35;Tuleva Maailma Aktsiate Pensionifond
        SUB;EE3600109435;A;12.06.2026;12.06.2026;15.06.2026;;0;2500.5;Tuleva Maailma Aktsiate Pensionifond
        SUB;EE3600109435;A;10.06.2026;10.06.2026;11.06.2026;;0;9999.99;Tuleva Maailma Aktsiate Pensionifond
        SWS;EE3600109435;A;11.06.2026;11.06.2026;15.06.2026;;0;0;Tuleva Maailma Aktsiate Pensionifond
        """;

    R45ParseResult result =
        parser.parse(csv, TODAY, Map.of("EE3600109435", new BigDecimal("1.25")));

    assertResult(result.fundResults().get("TUK75"), "4020.85", "953.89625", "3066.95375");
    assertThat(result.unvaluedRows()).isEmpty();
    assertThat(result.unknownRows()).isEmpty();
  }

  @Test
  void readsUnitsInTheCommaDecimalFormat_asUnitsNotThousands() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600109435;1,25000;523,117;0;15.06.2026
        SUB;EE3600109435;1,25000;0;1520,35;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK75"), "1520.35", "653.89625", "866.45375");
  }

  @Test
  void refusesAReportWithoutTheSettlementDateColumn_insteadOfCountingSettledRowsAgain() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa
        SUB;EE3600109435;0.80000;0;1500.00
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAReportWhoseUnitsAndSumsUseDifferentSeparators_insteadOfReadingThousands() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600109435;;523.117;0;15.06.2026
        SUB;EE3600109435;;0;418,49;15.06.2026
        """;

    assertThatThrownBy(
            () -> parser.parse(csv, TODAY, Map.of("EE3600109435", new BigDecimal("1.25"))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void readsAReportWhoseOnlySeparatorsAreSmallUnitCounts() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600109435;;240.000;0;15.06.2026
        RED;EE3600109435;;523.117;0;16.06.2026
        """;

    R45ParseResult result =
        parser.parse(csv, TODAY, Map.of("EE3600109435", new BigDecimal("1.25")));

    assertResult(result.fundResults().get("TUK75"), "0", "953.89625", "-953.89625");
  }

  @Test
  void refusesAFundRowWhoseSettlementDateIsNotADate_insteadOfCountingItAsUnsettled() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;2026-06-11
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void countsAFundRowWithABlankSettlementDateAsNotYetSettled() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK75"), "1500.00", "0", "1500.00");
  }

  @Test
  void recordsAnotherFundsRowWithAnUnparseableSettlementDate_withoutRefusingTheReport() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE0000000000;0.80000;0;1500.00;2026-06-11
        SUB;EE3600109435;0.80000;0;1500.00;15.06.2026
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK75"), "1500.00", "0", "1500.00");
    assertThat(result.unknownRows())
        .containsExactly(new R45UnknownRow("SUB", "EE0000000000", null));
  }

  @Test
  void countsAShortFundRowWithoutItsSettlementDateCellAsNotYetSettled() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00
        """;

    R45ParseResult result = parser.parse(csv, TODAY, Map.of());

    assertResult(result.fundResults().get("TUK75"), "1500.00", "0", "1500.00");
  }

  @Test
  void refusesAFundRowWhoseSettlementDateIsImpossible() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;31.02.2026
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAReportWhoseOtherManagersRowHasAnImpossibleSettlementDate() {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE0000000000;0.80000;0;1500.00;00.06.2026
        SUB;EE3600109435;0.80000;0;1500.00;15.06.2026
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAnImpossibleTehtudDate() {
    String csv =
        """
        Tehtud: 31.02.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;15.06.2026
        """;

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {"RED;", "XYZ;EE3600109435", ";EE3600109435", "SUB;EE0000000000"})
  void refusesAReportWithAnImpossibleSettlementDateInAnyRow_skippedOrNot(String typeAndIsin) {
    String csv =
        """
        Tehtud: 12.06.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;15.06.2026
        %s;0.90000;0;300.00;31.02.2026
        """
            .formatted(typeAndIsin);

    assertThatThrownBy(() -> parser.parse(csv, TODAY, Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
