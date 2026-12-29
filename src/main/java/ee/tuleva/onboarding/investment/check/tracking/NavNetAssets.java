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
    var openingSecurities = securitiesValue(fund, previousDate, opening);
    var openingNetAssets = opening.withSecuritiesValuedAt(openingSecurities);
    var closingNetAssets =
        closing.withSecuritiesValuedAt(securitiesValue(fund, checkDate, closing));
    if (openingNetAssets == null || closingNetAssets == null) {
      return null;
    }
    return new NetAssets(openingSecurities, openingNetAssets, closingNetAssets);
  }

  private BigDecimal securitiesValue(
      TulevaFund fund, LocalDate navDate, CustodianNetAssets custodian) {
    var valuedByTheNav = navReportHoldings.find(fund, navDate).securitiesValue();
    if (valuedByTheNav != null) {
      return valuedByTheNav;
    }
    log.warn(
        "No NAV report securities for the NAV bridge, using the custodian's values: fund={}, navDate={}",
        fund,
        navDate);
    return custodian.securities();
  }
}
