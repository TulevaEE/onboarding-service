package ee.tuleva.onboarding.investment.epis.parser;

import static ee.tuleva.onboarding.investment.epis.parser.EpisCsvParser.findValue;
import static ee.tuleva.onboarding.investment.epis.parser.EpisDates.findDate;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

final class R45SettlementDates {

  private static final String COLUMN = "Täitmise kuupäev";
  private static final String COLUMN_WITHOUT_DIACRITICS = "taitmise kuupaev";

  private R45SettlementDates() {}

  static void requireColumn(EpisCsv parsed) {
    if (!parsed.hasColumn(COLUMN, COLUMN_WITHOUT_DIACRITICS)) {
      throw new IllegalArgumentException(
          "R45 settlement date column missing: column=" + COLUMN + ", headers=" + parsed.headers());
    }
  }

  static void requireRealDates(List<Map<String, String>> rows) {
    rows.forEach(R45SettlementDates::requireRealDate);
  }

  static boolean isBefore(Map<String, String> row, LocalDate today, String typeCode, String isin) {
    String value = findValue(row, COLUMN, COLUMN_WITHOUT_DIACRITICS);
    if (value == null || value.isBlank()) {
      return false;
    }
    LocalDate settlementDate = findDate(value);
    if (settlementDate == null) {
      requireNotAFundRow(value, typeCode, isin);
      return false;
    }
    return settlementDate.isBefore(today);
  }

  private static void requireRealDate(Map<String, String> row) {
    String value = findValue(row, COLUMN, COLUMN_WITHOUT_DIACRITICS);
    if (value == null) {
      return;
    }
    try {
      findDate(value);
    } catch (IllegalArgumentException impossibleDate) {
      throw new IllegalArgumentException(
          "R45 settlement date impossible: value="
              + value
              + ", typeCode="
              + findValue(row, "tehingu liik")
              + ", isin="
              + findValue(row, "isin"),
          impossibleDate);
    }
  }

  private static void requireNotAFundRow(String value, String typeCode, String isin) {
    if (TulevaFund.findByIsin(isin).isPresent()) {
      throw new IllegalArgumentException(
          "R45 settlement date unparseable: value="
              + value
              + ", typeCode="
              + typeCode
              + ", isin="
              + isin);
    }
  }
}
