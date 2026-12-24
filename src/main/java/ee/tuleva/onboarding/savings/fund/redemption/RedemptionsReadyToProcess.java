package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.VERIFIED;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;

import ee.tuleva.onboarding.savings.FundNavProvider;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
@Profile("!staging")
class RedemptionsReadyToProcess {

  private final RedemptionRequestRepository redemptionRequestRepository;
  private final FundNavProvider navProvider;

  List<RedemptionRequest> acceptedBefore(Instant cutoff, LocalDate dealingDate) {
    List<RedemptionRequest> requests =
        redemptionRequestRepository.findAcceptedBefore(VERIFIED, cutoff);
    if (requests.isEmpty()) {
      return requests;
    }

    var heldDealingDay =
        navProvider.findDealingDayWaitingForTheRelease(
            TKF100, dealingDate, acceptedTimes(requests));
    if (heldDealingDay.isPresent()) {
      log.info(
          "Redemptions wait for a dealing day's NAV, held for review until it is released: navDate={}, heldNavDate={}, requests={}",
          dealingDate,
          heldDealingDay.get(),
          requests.size());
      return List.of();
    }
    return requests;
  }

  private static List<Instant> acceptedTimes(List<RedemptionRequest> requests) {
    return requests.stream()
        .map(RedemptionsReadyToProcess::acceptedAt)
        .filter(Objects::nonNull)
        .toList();
  }

  private static @Nullable Instant acceptedAt(RedemptionRequest request) {
    Instant requeuedAt = request.getRequeuedAt();
    return requeuedAt != null ? requeuedAt : request.getRequestedAt();
  }
}
