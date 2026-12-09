package ee.tuleva.onboarding.investment.epis;

import ee.tuleva.onboarding.investment.epis.R45TransactionType.Direction;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public record R45Row(Direction direction, BigDecimal valueEur, @Nullable LocalDate settlementDate) {

  static R45Row fromStored(Map<?, ?> row) {
    Object settlementDate = row.get("settlementDate");
    return new R45Row(
        Direction.valueOf(String.valueOf(row.get("direction"))),
        new BigDecimal(String.valueOf(row.get("valueEur"))),
        settlementDate == null ? null : LocalDate.parse(String.valueOf(settlementDate)));
  }

  Map<String, Object> stored() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("direction", direction.name());
    map.put("valueEur", valueEur.toPlainString());
    if (settlementDate != null) {
      map.put("settlementDate", settlementDate.toString());
    }
    return map;
  }
}
