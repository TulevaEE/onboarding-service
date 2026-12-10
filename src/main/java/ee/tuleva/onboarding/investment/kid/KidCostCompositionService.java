package ee.tuleva.onboarding.investment.kid;

import ee.tuleva.onboarding.investment.fees.ocf.OcfForANewKid;
import ee.tuleva.onboarding.investment.fees.ocf.OcfPublicationRefusedException;
import ee.tuleva.onboarding.investment.fees.ocf.OcfPublicationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class KidCostCompositionService {

  private final OcfPublicationService ocfPublications;
  private final TransactionCostRepository transactionCostRepository;
  private final KidFiguresService kidFiguresService;

  ComposedKidFigures figures(
      TulevaFund fund, YearMonth ocfMonth, LocalDate validFrom, long transactionCostId) {
    refuseUnlessAfterTheOcfMonth(ocfMonth, validFrom);
    var transactionCosts = transactionCostsOf(fund, transactionCostId, validFrom);
    var costs = new KidOngoingCosts(ocfForANewKid(fund, ocfMonth, validFrom), transactionCosts);
    refuseUnlessAYearlyFraction(costs.ongoingCharges());
    var figures = kidFiguresService.figures(fund, costs.ongoingCharges());
    return new ComposedKidFigures(figures, costs.composition(figures.firstYearCosts()));
  }

  private StoredTransactionCost transactionCostsOf(TulevaFund fund, long id, LocalDate validFrom) {
    return transactionCostRepository
        .findById(id)
        .filter(stored -> stored.fund() == fund && stored.kidFigure() != null)
        .filter(stored -> stored.period().to().isBefore(validFrom))
        .orElseThrow(
            () ->
                new InvalidKidRequestException(
                    "No KID transaction-cost figure of the fund from data ending before the KID"
                        + " takes effect: fund=%s, id=%d, validFrom=%s"
                            .formatted(fund, id, validFrom)));
  }

  private OcfForANewKid ocfForANewKid(TulevaFund fund, YearMonth month, LocalDate validFrom) {
    try {
      return ocfPublications.forANewKid(fund, month, validFrom);
    } catch (OcfPublicationRefusedException refusal) {
      throw new KidCalculationRefusedException(
          "OCF for the KID refused: " + refusal.getMessage(), refusal);
    }
  }

  private static void refuseUnlessAfterTheOcfMonth(YearMonth ocfMonth, LocalDate validFrom) {
    if (!validFrom.isAfter(ocfMonth.atEndOfMonth())) {
      throw new InvalidKidRequestException(
          "A KID takes effect only after the month its OCF was calculated for: ocfMonth=%s, validFrom=%s"
              .formatted(ocfMonth, validFrom));
    }
  }

  private static void refuseUnlessAYearlyFraction(BigDecimal ongoingCharges) {
    if (!OngoingChargesRange.isAYearlyFraction(ongoingCharges)) {
      throw new KidCalculationRefusedException(
          "Ongoing charges of the KID are not a fraction per year below 0.05: ongoingCharges="
              + ongoingCharges);
    }
  }
}
