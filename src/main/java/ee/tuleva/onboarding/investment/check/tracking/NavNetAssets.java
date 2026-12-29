package ee.tuleva.onboarding.investment.check.tracking;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class NavNetAssets {

  private final NavReportHoldings navReportHoldings;

  NetAssets between(
      TulevaFund fund,
      LocalDate previousDate,
      LocalDate checkDate,
      CustodianNetAssets opening,
      CustodianNetAssets closing) {
    var openingAtNav = navReportHoldings.find(fund, previousDate).securities();
    var closingAtNav = navReportHoldings.find(fund, checkDate).securities();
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

  private static NetAssets between(
      CustodianNetAssets opening,
      CustodianNetAssets closing,
      SecuritiesHeld openingSecurities,
      SecuritiesHeld closingSecurities) {
    return new NetAssets(
        openingSecurities,
        opening.withSecuritiesValuedAt(openingSecurities),
        closing.withSecuritiesValuedAt(closingSecurities));
  }
}
