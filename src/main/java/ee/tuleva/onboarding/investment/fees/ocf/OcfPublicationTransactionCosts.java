package ee.tuleva.onboarding.investment.fees.ocf;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OcfPublicationTransactionCosts {

  private final OcfPublicationRepository publicationRepository;

  public Optional<Long> kidTransactionCostIdOf(KidFigure figure) {
    return publicationRepository.findKidTransactionCostIdOf(figure.publicationId());
  }
}
