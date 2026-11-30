package ee.tuleva.onboarding.investment.officialnav;

import static java.util.stream.StreamSupport.stream;
import static org.apache.poi.ss.usermodel.CellType.NUMERIC;
import static org.apache.poi.ss.usermodel.CellType.STRING;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jspecify.annotations.Nullable;

final class NavSpreadsheet {

  private static final String DATE_HEADER = "Date";
  private static final String NAV_HEADER = "NAV";
  private static final DateTimeFormatter DAY_MONTH_YEAR = DateTimeFormatter.ofPattern("dd.MM.yyyy");

  private NavSpreadsheet() {}

  static SortedMap<LocalDate, BigDecimal> navs(byte[] xlsx) {
    return withWorkbook(
        xlsx,
        workbook ->
            stream(workbook.spliterator(), false)
                .flatMap(
                    sheet -> NavColumns.of(sheet).map(columns -> columns.navsBelow(sheet)).stream())
                .findFirst()
                .orElseThrow(
                    () ->
                        new IllegalStateException(
                            "Issuer NAV spreadsheet has no Date and NAV header row")));
  }

  static Optional<String> valueLabelled(byte[] xlsx, String label) {
    return withWorkbook(
        xlsx,
        workbook ->
            stream(workbook.spliterator(), false)
                .flatMap(sheet -> stream(sheet.spliterator(), false))
                .filter(row -> text(firstCell(row)).filter(label::equals).isPresent())
                .flatMap(row -> text(row.getCell(row.getFirstCellNum() + 1)).stream())
                .findFirst());
  }

  private static <T> T withWorkbook(byte[] xlsx, Function<Workbook, T> reader) {
    try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
      return reader.apply(workbook);
    } catch (IOException e) {
      throw new UncheckedIOException("Issuer NAV spreadsheet could not be read", e);
    }
  }

  private static @Nullable Cell firstCell(Row row) {
    return row.getFirstCellNum() < 0 ? null : row.getCell(row.getFirstCellNum());
  }

  private static Optional<String> text(@Nullable Cell cell) {
    if (cell == null || cell.getCellType() != STRING) {
      return Optional.empty();
    }
    return Optional.of(cell.getStringCellValue().trim()).filter(value -> !value.isEmpty());
  }

  private static Optional<LocalDate> date(@Nullable Cell cell) {
    if (cell != null
        && cell.getCellType() == NUMERIC
        && DateUtil.isValidExcelDate(cell.getNumericCellValue())) {
      return Optional.of(DateUtil.getLocalDateTime(cell.getNumericCellValue()).toLocalDate());
    }
    return text(cell).flatMap(NavSpreadsheet::dayMonthYear);
  }

  private static Optional<LocalDate> dayMonthYear(String value) {
    try {
      return Optional.of(LocalDate.parse(value, DAY_MONTH_YEAR));
    } catch (DateTimeParseException e) {
      return Optional.empty();
    }
  }

  private static Optional<BigDecimal> nav(@Nullable Cell cell) {
    if (cell != null && cell.getCellType() == NUMERIC) {
      return Optional.of(BigDecimal.valueOf(cell.getNumericCellValue()));
    }
    return Optional.empty();
  }

  private record NavColumns(int headerRow, int dateColumn, int navColumn) {

    static Optional<NavColumns> of(Sheet sheet) {
      return stream(sheet.spliterator(), false)
          .flatMap(
              row ->
                  columnHeaded(row, DATE_HEADER)
                      .flatMap(
                          dateColumn ->
                              columnHeaded(row, NAV_HEADER)
                                  .map(
                                      navColumn ->
                                          new NavColumns(row.getRowNum(), dateColumn, navColumn)))
                      .stream())
          .findFirst();
    }

    private static Optional<Integer> columnHeaded(Row row, String header) {
      return IntStream.range(Math.max(row.getFirstCellNum(), 0), Math.max(row.getLastCellNum(), 0))
          .filter(column -> text(row.getCell(column)).filter(header::equals).isPresent())
          .boxed()
          .findFirst();
    }

    SortedMap<LocalDate, BigDecimal> navsBelow(Sheet sheet) {
      var navs = new TreeMap<LocalDate, BigDecimal>();
      stream(sheet.spliterator(), false)
          .filter(row -> row.getRowNum() > headerRow)
          .forEach(
              row ->
                  date(row.getCell(dateColumn))
                      .ifPresent(
                          date ->
                              nav(row.getCell(navColumn)).ifPresent(nav -> navs.put(date, nav))));
      return navs;
    }
  }
}
