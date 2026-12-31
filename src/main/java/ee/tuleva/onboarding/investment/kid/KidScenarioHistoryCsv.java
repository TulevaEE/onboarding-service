package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.config.http.CsvDownload.ESTONIAN_DATE;

import ee.tuleva.onboarding.config.http.CsvDownload;
import java.util.List;

record KidScenarioHistoryCsv(List<ScenarioHistoryRow> rows) {

  private static final List<String> HEADER =
      List.of(
          "Seisuga",
          "Allikas",
          "Hoidmisperiood (aastat)",
          "Stsenaarium",
          "Summa (EUR)",
          "Keskmine aastane tootlus (%)");
  private static final int FRACTION_TO_PERCENT = 2;

  byte[] toBytes() {
    return CsvDownload.bytes(HEADER, rows.stream().map(KidScenarioHistoryCsv::asPrinted).toList());
  }

  private static List<String> asPrinted(ScenarioHistoryRow row) {
    return List.of(
        ESTONIAN_DATE.format(row.asOf()),
        row.source().asTheTableNamesIt(),
        String.valueOf(row.horizonYears()),
        row.scenario().asTheKidNamesIt(),
        row.amountEur().toPlainString(),
        row.averageReturnPerYear().movePointRight(FRACTION_TO_PERCENT).toPlainString());
  }
}
