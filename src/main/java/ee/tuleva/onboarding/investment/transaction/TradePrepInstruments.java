package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class TradePrepInstruments {

  private final PositionAssembler positionAssembler;
  private final ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;

  List<String> heldOrInTheModel(
      TulevaFund fund, Optional<LocalDate> positionDate, LocalDate asOfDate) {
    return Stream.concat(heldIsins(fund, positionDate), modelIsins(fund, asOfDate))
        .distinct()
        .sorted()
        .toList();
  }

  private Stream<String> heldIsins(TulevaFund fund, Optional<LocalDate> positionDate) {
    return positionDate.stream()
        .flatMap(date -> positionAssembler.reportPositions(fund, date).stream())
        .filter(TradePrepInstruments::isNotSoldOut)
        .map(PositionSnapshot::isin)
        .filter(Objects::nonNull);
  }

  private Stream<String> modelIsins(TulevaFund fund, LocalDate asOfDate) {
    return modelPortfolioAllocationRepository.findLatestByFundAsOf(fund, asOfDate).stream()
        .filter(allocation -> allocation.getWeight().signum() > 0)
        .map(ModelPortfolioAllocation::getIsin)
        .filter(Objects::nonNull);
  }

  private static boolean isNotSoldOut(PositionSnapshot position) {
    BigDecimal quantity = position.quantity();
    return quantity == null || quantity.signum() != 0;
  }
}
