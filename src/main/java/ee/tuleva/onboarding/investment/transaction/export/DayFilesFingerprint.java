package ee.tuleva.onboarding.investment.transaction.export;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Map.Entry.comparingByKey;
import static org.apache.poi.ss.usermodel.Row.MissingCellPolicy.CREATE_NULL_AS_BLANK;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.jspecify.annotations.Nullable;

public record DayFilesFingerprint(String value) {

  private static final int SEB_ETF_INSTRUCTION_TYPE_COLUMN = 4;
  private static final String SEB_FUND_LINE_BREAK = "\n";
  private static final String SEB_FUND_DELIMITER = ";";
  private static final Comparator<List<String>> CELL_BY_CELL =
      (first, second) ->
          Arrays.compare(first.toArray(String[]::new), second.toArray(String[]::new));

  public static DayFilesFingerprint of(Map<ExportFile, byte[]> brokerFiles) {
    MessageDigest sha256 = sha256();
    brokerFiles.entrySet().stream()
        .sorted(comparingByKey())
        .forEach(
            file ->
                fingerprintedCells(file.getKey(), file.getValue())
                    .map(DayFilesFingerprint::inAnOrderIndependentOfHowTheOrdersWereRead)
                    .ifPresent(rows -> digest(sha256, file.getKey(), rows)));
    return new DayFilesFingerprint(HexFormat.of().formatHex(sha256.digest()));
  }

  private static Optional<List<List<String>>> fingerprintedCells(ExportFile file, byte[] content) {
    return switch (file) {
      case SEB_FUND -> Optional.of(csvCells(content));
      case SEB_ETF ->
          Optional.of(withoutColumn(xlsxCells(content), SEB_ETF_INSTRUCTION_TYPE_COLUMN));
      case FT_ETF -> Optional.of(xlsxCells(content));
      case GENERIC_ORDERS, UUID_WORKBOOK -> Optional.empty();
    };
  }

  private static List<List<String>> inAnOrderIndependentOfHowTheOrdersWereRead(
      List<List<String>> rows) {
    return rows.stream().sorted(CELL_BY_CELL).toList();
  }

  private static void digest(MessageDigest sha256, ExportFile file, List<List<String>> rows) {
    digestText(sha256, file.name());
    digestCount(sha256, rows.size());
    rows.forEach(
        row -> {
          digestCount(sha256, row.size());
          row.forEach(cell -> digestText(sha256, cell));
        });
  }

  private static void digestCount(MessageDigest sha256, int count) {
    sha256.update(ByteBuffer.allocate(Integer.BYTES).putInt(count).array());
  }

  private static void digestText(MessageDigest sha256, String text) {
    byte[] bytes = text.getBytes(UTF_8);
    digestCount(sha256, bytes.length);
    sha256.update(bytes);
  }

  private static List<List<String>> csvCells(byte[] csv) {
    return Arrays.stream(new String(csv, UTF_8).split(SEB_FUND_LINE_BREAK, -1))
        .map(line -> List.of(line.split(SEB_FUND_DELIMITER, -1)))
        .toList();
  }

  private static List<List<String>> xlsxCells(byte[] xlsx) {
    try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
      Sheet sheet = workbook.getSheetAt(0);
      return IntStream.rangeClosed(0, sheet.getLastRowNum())
          .mapToObj(sheet::getRow)
          .map(DayFilesFingerprint::rowCells)
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException("Broker file is not a readable workbook", e);
    }
  }

  private static List<String> rowCells(@Nullable Row row) {
    if (row == null) {
      return List.of();
    }
    return IntStream.range(0, Math.max(row.getLastCellNum(), 0))
        .mapToObj(column -> row.getCell(column, CREATE_NULL_AS_BLANK))
        .map(DayFilesFingerprint::cellValue)
        .toList();
  }

  private static String cellValue(Cell cell) {
    return switch (cell.getCellType()) {
      case STRING -> cell.getStringCellValue();
      case NUMERIC ->
          BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
      case BOOLEAN -> Boolean.toString(cell.getBooleanCellValue());
      case BLANK -> "";
      case FORMULA, ERROR, _NONE ->
          throw new IllegalStateException(
              "Broker file cell has no plain value: cellType="
                  + cell.getCellType()
                  + ", address="
                  + cell.getAddress());
    };
  }

  private static List<List<String>> withoutColumn(List<List<String>> rows, int column) {
    return rows.stream()
        .map(
            row ->
                IntStream.range(0, row.size())
                    .filter(index -> index != column)
                    .mapToObj(row::get)
                    .toList())
        .toList();
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 not available", e);
    }
  }
}
