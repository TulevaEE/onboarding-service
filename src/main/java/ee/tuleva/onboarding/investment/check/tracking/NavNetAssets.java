package ee.tuleva.onboarding.investment.check.tracking;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class NavNetAssets {

  private final NavReportHoldings navReportHoldings;

  @Nullable NetAssets between(
      TulevaFund fund,
      LocalDate previousDate,
      LocalDate checkDate,
      CustodianNetAssets opening,
      CustodianNetAssets closing) {
    var openingAtNav = navReportHoldings.find(fund, previousDate).securitiesValue();
    var closingAtNav = navReportHoldings.find(fund, checkDate).securitiesValue();
    if (openingAtNav == null || closingAtNav == null) {
      log.warn(
          "NAV report securities missing for a day of the NAV bridge, using the custodian's values for both days: fund={}, previousDate={}, checkDate={}",
          fund,
          previousDate,
          checkDate);
      return between(opening, closing, opening.securities(), closing.securities());
    }
    return between(opening, closing, openingAtNav, closingAtNav);
  }

  private static @Nullable NetAssets between(
      CustodianNetAssets opening,
      CustodianNetAssets closing,
      BigDecimal openingSecurities,
      BigDecimal closingSecurities) {
    var openingNetAssets = opening.withSecuritiesValuedAt(openingSecurities);
    var closingNetAssets = closing.withSecuritiesValuedAt(closingSecurities);
    if (openingNetAssets == null || closingNetAssets == null) {
      return null;
    }
    return new NetAssets(openingSecurities, openingNetAssets, closingNetAssets);
  }
}
