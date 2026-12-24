package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Map;

record DocumentRow(int number, Map<String, String> values) {

  TulevaFund fund() {
    String code = text("fund");
    return Arrays.stream(TulevaFund.values())
        .filter(fund -> fund.name().equals(code))
        .findFirst()
        .orElseThrow(() -> new UnreadableRowException(number, "fund"));
  }

  String isin() {
    return text("isin");
  }

  LocalDate effectiveDate() {
    try {
      return LocalDate.parse(text("effectiveDate"));
    } catch (DateTimeParseException e) {
      throw new UnreadableRowException(number, "effectiveDate");
    }
  }

  BigDecimal decimal(String field) {
    try {
      return new BigDecimal(text(field));
    } catch (NumberFormatException e) {
      throw new UnreadableRowException(number, field);
    }
  }

  private String text(String field) {
    String value = values.get(field);
    if (value == null || value.isBlank()) {
      throw new UnreadableRowException(number, field);
    }
    return value.strip();
  }
}
