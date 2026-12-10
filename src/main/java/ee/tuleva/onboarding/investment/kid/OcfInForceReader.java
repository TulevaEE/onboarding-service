package ee.tuleva.onboarding.investment.kid;

import ee.tuleva.onboarding.investment.fees.ocf.KidFigure;
import ee.tuleva.onboarding.investment.fees.ocf.OcfForANewKid;
import ee.tuleva.onboarding.investment.fees.ocf.OcfPublicationService;
import ee.tuleva.onboarding.investment.fees.ocf.OcfPublicationTransactionCosts;
import ee.tuleva.onboarding.investment.fees.ocf.OcfSnapshot;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.YearMonth;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class OcfInForceReader {

  private final OcfPublicationService ocfPublications;
  private final OcfPublicationTransactionCosts publicationTransactionCosts;
  private final TransactionCostRepository transactionCostRepository;

  Optional<OcfInForce> atTheEndOf(TulevaFund fund, YearMonth month) {
    return ocfPublications
        .figureInForceOn(fund, month.atEndOfMonth())
        .map(
            kid ->
                ocfPublications
                    .calculationOf(kid)
                    .map(calculation -> calculatedFrom(kid, calculation))
                    .orElseGet(() -> new OcfInForce(OcfBasis.given(kid), null)));
  }

  private OcfInForce calculatedFrom(KidFigure kid, OcfSnapshot calculation) {
    return publicationTransactionCosts
        .kidTransactionCostIdOf(kid)
        .map(transactionCostId -> withTheTransactionCostFigure(kid, calculation, transactionCostId))
        .orElseGet(() -> new OcfInForce(OcfBasis.calculated(kid, calculation), null));
  }

  private OcfInForce withTheTransactionCostFigure(
      KidFigure kid, OcfSnapshot calculation, long transactionCostId) {
    var ongoingCosts =
        new KidOngoingCosts(
            OcfForANewKid.inForce(kid, calculation),
            transactionCostRepository
                .findById(transactionCostId)
                .filter(stored -> stored.kidFigure() != null)
                .orElseThrow(
                    () ->
                        new IllegalStateException(
                            "The KID in force names no KID transaction-cost figure: publicationId=%d,"
                                    .formatted(kid.publicationId())
                                + " kidTransactionCostId=%d".formatted(transactionCostId))));
    return new OcfInForce(
        OcfBasis.withTransactionCostFigure(kid, calculation, ongoingCosts), ongoingCosts);
  }
}
