package ee.tuleva.onboarding.institutionalsector;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

final class EconomicUnitListWorkbook {

  static final List<String> STATISTICS_ESTONIA_HEADERS =
      List.of(
          "Registrikood",
          "Nimi",
          "EMTAK2025 Tähtkoodiga valdkond",
          "EMTAK2025 4-kohaline kood",
          "Institutsionaalsete sektorite Eesti jaoks kohandatud klassifikaator 2010",
          "Kliendi/emitendi identifikaator (vastavalt Eesti Panga presidendi 13. mai 2025"
              + " määrusele nr 3)",
          "Kliendi/emitendi täiendava määratluse identifikaator (vastavalt Eesti Panga presidendi"
              + " 13. mai 2025 määrusele nr 3 (identifikaatorid 5, 23, 24)",
          "Üksuse registreerimise kuupäev",
          "Üksuse registrist kustutamise kuupäev",
          "Muudatuse või lisamise kuupäev");

  private static final int HEADER_ROW = 2;
  private static final int ESA_SECTOR_COLUMN = 4;

  private EconomicUnitListWorkbook() {}

  static byte[] economicUnitList(String sheetName, InstitutionalSector... units) {
    return economicUnitList(sheetName, STATISTICS_ESTONIA_HEADERS, units);
  }

  static byte[] economicUnitListWithoutTheSectorColumn(InstitutionalSector... units) {
    var headers =
        STATISTICS_ESTONIA_HEADERS.stream()
            .map(header -> header.startsWith("Institutsionaalsete") ? "Sektor" : header)
            .toList();
    return economicUnitList("Üksuste nimekiri 1.12.2026", headers, units);
  }

  private static byte[] economicUnitList(
      String sheetName, List<String> headers, InstitutionalSector... units) {
    try (var workbook = new XSSFWorkbook();
        var bytes = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet(sheetName);
      sheet.createRow(0).createCell(0).setCellValue("Üksuste kehtiv andmestik.");
      writeHeaders(sheet, headers);
      sheet.createRow(HEADER_ROW + 1).createCell(6).setCellValue("ja määrusele nr 11");
      for (var i = 0; i < units.length; i++) {
        writeUnit(sheet.createRow(HEADER_ROW + 2 + i), units[i]);
      }
      workbook.createSheet("Muudatused");
      workbook.write(bytes);
      return bytes.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void writeHeaders(Sheet sheet, List<String> headers) {
    var row = sheet.createRow(HEADER_ROW);
    for (var column = 0; column < headers.size(); column++) {
      row.createCell(column).setCellValue(headers.get(column));
    }
  }

  private static void writeUnit(Row row, InstitutionalSector unit) {
    if (unit.registryCode().chars().allMatch(Character::isDigit)) {
      row.createCell(0).setCellValue(Double.parseDouble(unit.registryCode()));
    } else {
      row.createCell(0).setCellValue(unit.registryCode());
    }
    row.createCell(1).setCellValue("Näidisettevõte OÜ");
    row.createCell(2).setCellValue("K");
    row.createCell(3).setCellValue("6499");
    row.createCell(ESA_SECTOR_COLUMN).setCellValue(unit.esaSector());
    row.createCell(5).setCellValue(unit.eestiPankClientIdentifier());
    if (unit.eestiPankAdditionalIdentifier() != null) {
      row.createCell(6).setCellValue(unit.eestiPankAdditionalIdentifier());
    }
    row.createCell(7).setCellValue(44166);
  }
}
