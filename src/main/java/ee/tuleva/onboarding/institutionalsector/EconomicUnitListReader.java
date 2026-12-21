package ee.tuleva.onboarding.institutionalsector;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.poi.UnsupportedFileFormatException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler.SheetContentsHandler;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

@Component
class EconomicUnitListReader {

  private static final Pattern LIST_DATE_ENDING_THE_SHEET_NAME =
      Pattern.compile("(\\d{1,2}\\.\\d{1,2}\\.\\d{4})$");
  private static final DateTimeFormatter ESTONIAN_DATE = DateTimeFormatter.ofPattern("d.M.yyyy");
  private static final boolean CACHED_FORMULA_RESULTS = false;

  EconomicUnitList read(byte[] xlsx) {
    try {
      var workbookOnDisk = Files.createTempFile("economic-unit-list", ".xlsx");
      try {
        Files.write(workbookOnDisk, xlsx);
        return readUnzippingFromDiskRatherThanIntoMemory(workbookOnDisk);
      } finally {
        Files.delete(workbookOnDisk);
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Economic unit list could not be stored for reading", e);
    }
  }

  private static EconomicUnitList readUnzippingFromDiskRatherThanIntoMemory(Path xlsx) {
    try (var workbook = OPCPackage.open(xlsx.toFile(), PackageAccess.READ)) {
      var reader = new XSSFReader(workbook);
      reader.setUseReadOnlySharedStringsTable(true);
      var sheets = reader.getSheetIterator();
      try (var firstSheet = sheets.next()) {
        var listDate = listDateOf(sheets.getSheetName());
        var units = new UnitRows();
        var parser = XMLHelper.newXMLReader();
        parser.setContentHandler(
            new XSSFSheetXMLHandler(
                reader.getStylesTable(),
                reader.getSharedStringsTable(),
                units,
                CACHED_FORMULA_RESULTS));
        parser.parse(new InputSource(firstSheet));
        return new EconomicUnitList(listDate, units.sectors());
      }
    } catch (IOException
        | OpenXML4JException
        | SAXException
        | ParserConfigurationException
        | UnsupportedFileFormatException e) {
      throw new IllegalStateException("Economic unit list could not be read", e);
    }
  }

  private static LocalDate listDateOf(String sheetName) {
    var date = LIST_DATE_ENDING_THE_SHEET_NAME.matcher(sheetName.strip());
    if (!date.find()) {
      throw new IllegalStateException(
          "Economic unit list sheet name carries no list date: sheetName=" + sheetName);
    }
    return LocalDate.parse(date.group(1), ESTONIAN_DATE);
  }

  private static final class UnitRows implements SheetContentsHandler {

    private final Map<Integer, String> cellsByColumn = new HashMap<>();
    private final List<InstitutionalSector> sectors = new ArrayList<>();
    private @Nullable Columns columns;

    @Override
    public void startRow(int rowNumber) {
      cellsByColumn.clear();
    }

    @Override
    public void cell(
        @Nullable String cellReference,
        @Nullable String formattedValue,
        @Nullable Comment comment) {
      if (cellReference != null && formattedValue != null && !formattedValue.isBlank()) {
        cellsByColumn.put((int) new CellReference(cellReference).getCol(), formattedValue.strip());
      }
    }

    @Override
    public void endRow(int rowNumber) {
      if (columns == null) {
        columns = Columns.ofHeader(cellsByColumn).orElse(null);
        return;
      }
      columns.unitIn(cellsByColumn).ifPresent(sectors::add);
    }

    List<InstitutionalSector> sectors() {
      if (columns == null) {
        throw new IllegalStateException("Economic unit list has no header row");
      }
      if (sectors.isEmpty()) {
        throw new IllegalStateException("Economic unit list has no units");
      }
      return List.copyOf(sectors);
    }
  }

  private record Columns(
      int registryCode, int esaSector, int clientIdentifier, int additionalIdentifier) {

    private static final String REGISTRY_CODE = "Registrikood";
    private static final String ESA_SECTOR = "Institutsionaalsete sektorite";
    private static final String CLIENT_IDENTIFIER = "Kliendi/emitendi identifikaator";
    private static final String ADDITIONAL_IDENTIFIER = "Kliendi/emitendi täiendava";

    static Optional<Columns> ofHeader(Map<Integer, String> header) {
      if (!header.containsValue(REGISTRY_CODE)) {
        return Optional.empty();
      }
      return Optional.of(
          new Columns(
              columnOf(header, REGISTRY_CODE::equals, REGISTRY_CODE),
              columnOf(header, startingWith(ESA_SECTOR), ESA_SECTOR),
              columnOf(header, startingWith(CLIENT_IDENTIFIER), CLIENT_IDENTIFIER),
              columnOf(header, startingWith(ADDITIONAL_IDENTIFIER), ADDITIONAL_IDENTIFIER)));
    }

    Optional<InstitutionalSector> unitIn(Map<Integer, String> row) {
      var code = row.get(registryCode);
      if (code == null) {
        return Optional.empty();
      }
      return Optional.of(
          new InstitutionalSector(
              code,
              required(row, esaSector, code),
              required(row, clientIdentifier, code),
              row.get(additionalIdentifier)));
    }

    private static String required(Map<Integer, String> row, int column, String registryCode) {
      var value = row.get(column);
      if (value == null) {
        throw new IllegalStateException(
            "Economic unit is missing a classification: registryCode="
                + registryCode
                + ", column="
                + CellReference.convertNumToColString(column));
      }
      return value;
    }

    private static Predicate<String> startingWith(String prefix) {
      return header -> header.startsWith(prefix);
    }

    private static int columnOf(
        Map<Integer, String> header, Predicate<String> matches, String expected) {
      return header.entrySet().stream()
          .filter(cell -> matches.test(cell.getValue()))
          .map(Map.Entry::getKey)
          .findFirst()
          .orElseThrow(
              () ->
                  new IllegalStateException(
                      "Economic unit list header is missing a column: expected=" + expected));
    }
  }
}
