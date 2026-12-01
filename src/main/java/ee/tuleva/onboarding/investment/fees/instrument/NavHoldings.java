package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.investment.fees.instrument.InstrumentPrice.NAV_REPORT;
import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.savings.fund.nav.NavAccountLine;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

record NavHoldings(LocalDate navDate, List<NavAccountLine> securityLines) {

  BigDecimal unitsOf(String isin) {
    return linesOf(isin).stream().map(NavAccountLine::units).reduce(ZERO, BigDecimal::add);
  }

  Optional<InstrumentPrice> priceOf(String isin) {
    return linesOf(isin).stream().flatMap(line -> priceOf(line).stream()).findFirst();
  }

  private Optional<InstrumentPrice> priceOf(NavAccountLine line) {
    var price = line.marketPrice();
    return price == null || price.signum() <= 0
        ? Optional.empty()
        : Optional.of(
            new InstrumentPrice(
                price, priceDateOrTheNavDateForLinesStoredWithoutOne(line), NAV_REPORT));
  }

  private LocalDate priceDateOrTheNavDateForLinesStoredWithoutOne(NavAccountLine line) {
    var priceDate = line.priceDate();
    return priceDate == null ? navDate : priceDate;
  }

  private List<NavAccountLine> linesOf(String isin) {
    return securityLines.stream().filter(line -> isin.equals(line.accountId())).toList();
  }
}
