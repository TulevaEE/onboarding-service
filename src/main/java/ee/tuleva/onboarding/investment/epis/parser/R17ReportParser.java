package ee.tuleva.onboarding.investment.epis.parser;

import static ee.tuleva.onboarding.investment.epis.parser.EpisCsvParser.findValue;
import static ee.tuleva.onboarding.investment.epis.parser.EpisDates.findDate;
import static java.math.BigDecimal.ZERO;
import static java.util.Objects.requireNonNullElse;

import ee.tuleva.onboarding.investment.epis.R17Result;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class R17ReportParser {

  private static final String HEADER_MARKER = "Väärtpaber";
  private static final BigDecimal MAX_REASONABLE_UNITS = new BigDecimal("100000000");
  private static final BigDecimal MIN_AMOUNT_TOLERANCE_EUR = new BigDecimal("0.02");
  private static final BigDecimal HALF_PRICE_STEP = new BigDecimal("0.000005");

  private final EpisCsvParser csvParser;

  public Map<String, R17Result> parse(String csv, LocalDate lockDate, LocalDate execDate) {
    EpisCsv parsed = csvParser.parse(csv, HEADER_MARKER);
    validateSeisugaDate(parsed.preHeaderLines(), lockDate, execDate);

    EpisNumberFormat numbers = parsed.numberFormatOf("nav", "hind", "osaku", "summa");
    Map<String, UnitAccumulator> accumulators = new LinkedHashMap<>();
    for (Map<String, String> row : parsed.rows()) {
      RowProcessor.processRow(numbers, row, accumulators);
    }

    Map<String, R17Result> results = new LinkedHashMap<>();
    accumulators.forEach(
        (fundCode, accumulator) ->
            results.put(fundCode, new R17Result(accumulator.pikUnits, accumulator.netUnits)));
    return results;
  }

  public @Nullable LocalDate seisugaDate(String csv) {
    return findSeisugaDate(csvParser.parse(csv, HEADER_MARKER).preHeaderLines());
  }

  private static void validateSeisugaDate(
      List<String> preHeaderLines, LocalDate lockDate, LocalDate execDate) {
    LocalDate seisuga = findSeisugaDate(preHeaderLines);
    if (seisuga == null) {
      throw new IllegalArgumentException(
          "R17 Seisuga date marker missing or unparseable: preHeaderLineCount="
              + preHeaderLines.size());
    }
    if (seisuga.isBefore(lockDate) || seisuga.isAfter(execDate)) {
      throw new IllegalArgumentException(
          "R17 Seisuga date outside active cycle window: seisuga="
              + seisuga
              + ", lockDate="
              + lockDate
              + ", execDate="
              + execDate);
    }
  }

  @Nullable
  private static LocalDate findSeisugaDate(List<String> preHeaderLines) {
    for (int i = 0; i < preHeaderLines.size(); i++) {
      String line = preHeaderLines.get(i);
      if (line.toLowerCase(Locale.ROOT).contains("seisuga")) {
        LocalDate sameLineDate = findDate(line);
        if (sameLineDate != null) {
          return sameLineDate;
        }
        return i + 1 < preHeaderLines.size() ? findDate(preHeaderLines.get(i + 1)) : null;
      }
    }
    return null;
  }

  private static void validateOurRow(
      EpisNumberFormat numbers,
      Map<String, String> row,
      String fund,
      String toiming,
      BigDecimal units) {
    if (units.compareTo(MAX_REASONABLE_UNITS) > 0) {
      throw new IllegalArgumentException(
          "R17 row units exceed sanity limit: fund=" + fund + ", units=" + units);
    }
    validateUnitsAgainstReportedAmount(numbers, row, fund, toiming, units);
  }

  private static void validateUnitsAgainstReportedAmount(
      EpisNumberFormat numbers,
      Map<String, String> row,
      String fund,
      String toiming,
      BigDecimal units) {
    String priceCell = findValue(row, "hind");
    String amountCell = findValue(row, "summa");
    if (priceCell == null || amountCell == null) {
      return;
    }
    BigDecimal reportedAmount = numbers.parse(amountCell);
    if (reportedAmount == null || isNotApplicable(reportedAmount)) {
      return;
    }
    BigDecimal price = requiredPrice(numbers, priceCell, fund, toiming, units);
    BigDecimal expectedAmount = units.multiply(price);
    if (expectedAmount.subtract(reportedAmount.abs()).abs().compareTo(amountTolerance(units)) > 0) {
      throw new IllegalArgumentException(
          "R17 units do not match the reported amount: fund="
              + fund
              + ", toiming="
              + toiming
              + ", units="
              + units
              + ", price="
              + price
              + ", expectedAmount="
              + expectedAmount
              + ", reportedAmount="
              + reportedAmount);
    }
  }

  private static boolean isNotApplicable(BigDecimal reportedAmount) {
    return reportedAmount.signum() == 0;
  }

  private static BigDecimal requiredPrice(
      EpisNumberFormat numbers, String priceCell, String fund, String toiming, BigDecimal units) {
    BigDecimal price = numbers.parse(priceCell);
    if (price == null || price.signum() <= 0) {
      throw new IllegalArgumentException(
          "R17 row has units and a reported amount but no usable price: fund="
              + fund
              + ", toiming="
              + toiming
              + ", units="
              + units
              + ", price="
              + priceCell);
    }
    return price;
  }

  private static BigDecimal amountTolerance(BigDecimal units) {
    return units.multiply(HALF_PRICE_STEP).max(MIN_AMOUNT_TOLERANCE_EUR);
  }

  private static BigDecimal requiredUnits(
      EpisNumberFormat numbers, Map<String, String> row, String fund, String toiming) {
    BigDecimal feeBearingUnits = numbers.parse(findValue(row, "osakud (teenustasuga)", "osakuid"));
    BigDecimal feeFreeUnits = numbers.parse(findValue(row, "osakud (teenustasuta)"));
    if (feeBearingUnits == null && feeFreeUnits == null) {
      throw new IllegalArgumentException(
          "R17 required units missing: fund=" + fund + ", toiming=" + toiming);
    }
    return requireNonNullElse(feeBearingUnits, ZERO).add(requireNonNullElse(feeFreeUnits, ZERO));
  }

  private static String requiredOperatorType(Map<String, String> row, String fund, String toiming) {
    String operatorType = lowerCase(findValue(row, "pf valitseja/pik"));
    if (operatorType.isEmpty()) {
      throw new IllegalArgumentException(
          "R17 operator column missing or blank: fund=" + fund + ", toiming=" + toiming);
    }
    return operatorType;
  }

  private static String trimmed(@Nullable String value) {
    return value == null ? "" : value.trim();
  }

  private static String lowerCase(@Nullable String value) {
    return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
  }

  private static final class UnitAccumulator {
    private BigDecimal pikUnits = ZERO;
    private BigDecimal netUnits = ZERO;
  }

  private static final class RowProcessor {

    private static void processRow(
        EpisNumberFormat numbers,
        Map<String, String> row,
        Map<String, UnitAccumulator> accumulators) {
      String fundRaw = trimmed(findValue(row, "väärtpaber", "vaartpaber"));
      String toiming = lowerCase(findValue(row, "toiming"));
      if (fundRaw.isEmpty() || toiming.isEmpty()) {
        return;
      }

      String operatorType = requiredOperatorType(row, fundRaw, toiming);
      BigDecimal units = requiredUnits(numbers, row, fundRaw, toiming).abs();
      if (units.signum() == 0) {
        return;
      }
      Optional<TulevaFund> fund = FundResolver.resolve(fundRaw);
      if (fund.isEmpty()) {
        return;
      }
      validateOurRow(numbers, row, fundRaw, toiming, units);

      UnitAccumulator accumulator =
          accumulators.computeIfAbsent(fund.get().getCode(), code -> new UnitAccumulator());
      applyToiming(accumulator, toiming, operatorType, units);
    }

    private static void applyToiming(
        UnitAccumulator accumulator, String toiming, String operatorType, BigDecimal units) {
      boolean isTagasivott = toiming.contains("tagasivõtt") || toiming.contains("tagasivott");
      boolean isValjalase = toiming.contains("väljalase") || toiming.contains("valjalase");
      boolean isPik = operatorType.contains("pik");

      if (isTagasivott && isPik) {
        accumulator.pikUnits = accumulator.pikUnits.add(units);
      } else if (isValjalase) {
        accumulator.netUnits = accumulator.netUnits.add(units);
      } else if (isTagasivott) {
        accumulator.netUnits = accumulator.netUnits.subtract(units);
      }
    }
  }
}
