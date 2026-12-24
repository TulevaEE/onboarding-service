package ee.tuleva.onboarding.investment.epis.parser;

import static ee.tuleva.onboarding.investment.epis.R45TransactionType.Direction.OUTFLOW;
import static ee.tuleva.onboarding.investment.epis.parser.EpisCsvParser.findValue;
import static ee.tuleva.onboarding.investment.epis.parser.EpisDates.findDate;

import ee.tuleva.onboarding.investment.epis.R45Result;
import ee.tuleva.onboarding.investment.epis.R45Row;
import ee.tuleva.onboarding.investment.epis.R45TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class R45ReportParser {

  private static final String HEADER_MARKER = "Tehingu liik";
  private static final BigDecimal MAX_REASONABLE_VALUE = new BigDecimal("100000000");

  private final EpisCsvParser csvParser;

  public R45ParseResult parse(
      String csv, LocalDate today, Map<String, BigDecimal> fallbackNavByIsin) {
    EpisCsv parsed = csvParser.parse(csv, HEADER_MARKER);
    validateTehtudDate(parsed.preHeaderLines(), today);
    R45SettlementDates.requireColumn(parsed);
    R45SettlementDates.requireRealDates(parsed.rows());

    EpisNumberFormat numbers = parsed.numberFormatOf("nav", "osaku", "summa");
    Map<String, BigDecimal> navByIsin = collectNavs(numbers, parsed.rows(), fallbackNavByIsin);
    Map<String, FlowAccumulator> flows = new LinkedHashMap<>();
    List<R45UnvaluedRow> unvaluedRows = new ArrayList<>();
    List<R45UnknownRow> unknownRows = new ArrayList<>();

    for (Map<String, String> row : parsed.rows()) {
      RowProcessor.processRow(numbers, row, today, navByIsin, flows, unvaluedRows, unknownRows);
    }

    Map<String, R45Result> fundResults = new LinkedHashMap<>();
    Map<String, List<R45Row>> rowsByFundCode = new LinkedHashMap<>();
    flows.forEach(
        (fundCode, accumulator) -> {
          fundResults.put(fundCode, accumulator.toResult());
          rowsByFundCode.put(fundCode, List.copyOf(accumulator.rows));
        });
    return new R45ParseResult(
        fundResults, List.copyOf(unvaluedRows), List.copyOf(unknownRows), rowsByFundCode);
  }

  private static Map<String, BigDecimal> collectNavs(
      EpisNumberFormat numbers,
      List<Map<String, String>> rows,
      Map<String, BigDecimal> fallbackNavByIsin) {
    Map<String, BigDecimal> navByIsin = new HashMap<>(fallbackNavByIsin);
    for (Map<String, String> row : rows) {
      String isin = normalizeIsin(findValue(row, "isin"));
      BigDecimal nav = findNav(numbers, row);
      if (!isin.isEmpty() && nav != null && nav.signum() > 0) {
        navByIsin.putIfAbsent(isin, nav);
      }
    }
    return navByIsin;
  }

  private static BigDecimal effectiveNav(
      EpisNumberFormat numbers,
      Map<String, String> row,
      Map<String, BigDecimal> navByIsin,
      String isin) {
    BigDecimal rowNav = findNav(numbers, row);
    if (rowNav != null && rowNav.signum() > 0) {
      return rowNav;
    }
    return navByIsin.getOrDefault(isin, BigDecimal.ZERO);
  }

  @Nullable
  private static BigDecimal findNav(EpisNumberFormat numbers, Map<String, String> row) {
    return numbers.parse(findValue(row, "nav"));
  }

  public static @Nullable LocalDate settlementDate(Map<String, String> row) {
    String settlementValue = findValue(row, "täitmise kuupäev", "taitmise kuupaev");
    return settlementValue == null ? null : findDate(settlementValue);
  }

  public LocalDate tehtudDateOn(String csv, LocalDate today) {
    return validateTehtudDate(csvParser.parse(csv, HEADER_MARKER).preHeaderLines(), today);
  }

  private static LocalDate validateTehtudDate(List<String> preHeaderLines, LocalDate today) {
    LocalDate tehtud = findTehtudDate(preHeaderLines);
    if (tehtud == null) {
      throw new IllegalArgumentException(
          "R45 Tehtud date marker missing or unparseable: preHeaderLineCount="
              + preHeaderLines.size());
    }
    if (!tehtud.equals(today)) {
      throw new IllegalArgumentException(
          "R45 report is stale: tehtud=" + tehtud + ", today=" + today);
    }
    return tehtud;
  }

  @Nullable
  private static LocalDate findTehtudDate(List<String> preHeaderLines) {
    for (String line : preHeaderLines) {
      if (line.toLowerCase(Locale.ROOT).contains("tehtud")) {
        return findDate(line);
      }
    }
    return null;
  }

  private static void validateMagnitude(BigDecimal units, BigDecimal amount) {
    if (units.abs().compareTo(MAX_REASONABLE_VALUE) > 0
        || amount.abs().compareTo(MAX_REASONABLE_VALUE) > 0) {
      throw new IllegalArgumentException(
          "R45 row value exceeds sanity limit: units=" + units + ", amount=" + amount);
    }
  }

  private static BigDecimal requiredNumber(
      EpisNumberFormat numbers,
      Map<String, String> row,
      String keyword,
      String typeCode,
      String isin) {
    BigDecimal value = numbers.parse(findValue(row, keyword));
    if (value == null) {
      throw new IllegalArgumentException(
          "R45 required value missing: column="
              + keyword
              + ", typeCode="
              + typeCode
              + ", isin="
              + isin);
    }
    return value;
  }

  private static String trimmedUpperCase(@Nullable String value) {
    return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
  }

  private static String normalizeIsin(@Nullable String value) {
    return value == null ? "" : value.trim().toUpperCase(Locale.ROOT).replaceAll("\\s", "");
  }

  private static final class RowProcessor {

    private static void processRow(
        EpisNumberFormat numbers,
        Map<String, String> row,
        LocalDate today,
        Map<String, BigDecimal> navByIsin,
        Map<String, FlowAccumulator> flows,
        List<R45UnvaluedRow> unvaluedRows,
        List<R45UnknownRow> unknownRows) {
      String typeCode = trimmedUpperCase(findValue(row, "tehingu liik"));
      String isin = normalizeIsin(findValue(row, "isin"));
      if (isIncompleteRow(typeCode, isin)) {
        return;
      }

      BigDecimal units = requiredNumber(numbers, row, "osakuid", typeCode, isin);
      BigDecimal amount = requiredNumber(numbers, row, "summa", typeCode, isin);
      validateMagnitude(units, amount);

      if (R45SettlementDates.isBefore(row, today, typeCode, isin)) {
        return;
      }

      Optional<TulevaFund> fund = TulevaFund.findByIsin(isin);
      Optional<R45TransactionType> type = R45TransactionType.find(typeCode);
      if (fund.isEmpty() || type.isEmpty()) {
        recordUnknownRow(typeCode, isin, fund, flows, unknownRows);
        return;
      }
      String fundCode = fund.get().getCode();

      LocalDate settlementDate = settlementDate(row);
      if (amount.signum() != 0) {
        accumulate(flows, fundCode, type.get(), amount.abs(), settlementDate);
        return;
      }
      if (units.signum() == 0) {
        return;
      }
      BigDecimal nav = effectiveNav(numbers, row, navByIsin, isin);
      if (nav.signum() == 0) {
        unvaluedRows.add(new R45UnvaluedRow(fundCode, type.get(), units, isin));
        flows.computeIfAbsent(fundCode, code -> new FlowAccumulator());
        return;
      }
      accumulate(flows, fundCode, type.get(), units.multiply(nav).abs(), settlementDate);
    }

    private static boolean isIncompleteRow(String typeCode, String isin) {
      if (typeCode.isEmpty() || isin.isEmpty()) {
        if (!typeCode.isEmpty()) {
          log.warn("R45 row dropped: reason=missingIsin, typeCode={}", typeCode);
        }
        return true;
      }
      return false;
    }

    private static void recordUnknownRow(
        String typeCode,
        String isin,
        Optional<TulevaFund> fund,
        Map<String, FlowAccumulator> flows,
        List<R45UnknownRow> unknownRows) {
      String knownFundCode = fund.map(TulevaFund::getCode).orElse(null);
      unknownRows.add(new R45UnknownRow(typeCode, isin, knownFundCode));
      if (knownFundCode != null) {
        flows.computeIfAbsent(knownFundCode, code -> new FlowAccumulator());
      }
    }

    private static void accumulate(
        Map<String, FlowAccumulator> flows,
        String fundCode,
        R45TransactionType type,
        BigDecimal orderValue,
        @Nullable LocalDate settlementDate) {
      flows
          .computeIfAbsent(fundCode, code -> new FlowAccumulator())
          .add(type, orderValue, settlementDate);
    }
  }

  private static final class FlowAccumulator {
    private BigDecimal inflow = BigDecimal.ZERO;
    private BigDecimal outflow = BigDecimal.ZERO;
    private final List<R45Row> rows = new ArrayList<>();

    private void add(
        R45TransactionType type, BigDecimal orderValue, @Nullable LocalDate settlementDate) {
      rows.add(new R45Row(type.getDirection(), orderValue, settlementDate));
      if (type.getDirection() == OUTFLOW) {
        outflow = outflow.add(orderValue);
      } else {
        inflow = inflow.add(orderValue);
      }
    }

    private R45Result toResult() {
      return new R45Result(inflow, outflow, inflow.subtract(outflow));
    }
  }
}
