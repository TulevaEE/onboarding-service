package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.DUPLICATE_ROW;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.ISIN_NOT_IN_INSTRUMENT_REFERENCE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.NO_ROWS;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.UNREADABLE_ROW;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.VERSION_DATES_DIFFER_WITHIN_FUND;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

final class DocumentRows {

  private DocumentRows() {}

  static <T extends FundRow> Read<T> read(
      List<Map<String, String>> rows, Function<DocumentRow, T> reader) {
    if (rows.isEmpty()) {
      return new Read<>(List.of(), List.of(new Reason(NO_ROWS)));
    }
    var values = new ArrayList<T>();
    var reasons = new ArrayList<Reason>();
    IntStream.range(0, rows.size())
        .mapToObj(index -> new DocumentRow(index + 1, rows.get(index)))
        .forEach(
            row -> {
              try {
                values.add(reader.apply(row));
              } catch (UnreadableRowException e) {
                reasons.add(new Reason(UNREADABLE_ROW, null, null, e.getMessage()));
              }
            });
    return new Read<>(List.copyOf(values), List.copyOf(reasons));
  }

  static <T extends FundRow> Stream<Reason> shapeReasons(List<T> rows) {
    return Stream.concat(duplicates(rows), versionDatesDifferWithinFund(rows));
  }

  static <T extends IsinRow> Stream<Reason> isinsNotIn(
      InstrumentReferenceRepository instruments, List<T> rows) {
    return rows.stream()
        .filter(row -> instruments.findByIsin(row.isin()).isEmpty())
        .map(row -> new Reason(ISIN_NOT_IN_INSTRUMENT_REFERENCE, row.fund(), row.isin()));
  }

  static <T extends FundRow> Map<TulevaFund, List<T>> byFund(List<T> rows) {
    return rows.stream().collect(groupingBy(FundRow::fund, TreeMap::new, toList()));
  }

  private static <T extends FundRow> Stream<Reason> duplicates(List<T> rows) {
    return rows.stream().collect(groupingBy(FundRow::key, counting())).entrySet().stream()
        .filter(entry -> entry.getValue() > 1)
        .map(entry -> new Reason(DUPLICATE_ROW, entry.getKey().fund(), entry.getKey().isin()));
  }

  private static <T extends FundRow> Stream<Reason> versionDatesDifferWithinFund(List<T> rows) {
    Map<TulevaFund, Set<LocalDate>> datesByFund =
        rows.stream()
            .collect(
                groupingBy(FundRow::fund, TreeMap::new, mapping(FundRow::effectiveDate, toSet())));
    return datesByFund.entrySet().stream()
        .filter(entry -> entry.getValue().size() > 1)
        .map(entry -> new Reason(VERSION_DATES_DIFFER_WITHIN_FUND, entry.getKey(), null));
  }

  record Read<T>(List<T> values, List<Reason> reasons) {
    boolean isReadable() {
      return reasons.isEmpty();
    }
  }
}
