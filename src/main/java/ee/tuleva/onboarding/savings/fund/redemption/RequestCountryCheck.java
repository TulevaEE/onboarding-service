package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding.REQUESTED_FROM_ANOTHER_COUNTRY;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding.REQUEST_COUNTRY_UNKNOWN;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding.RESIDENCE_RECENTLY_CHANGED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding.RESIDENCE_UNKNOWN;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.kyc.ResidenceHistory;
import ee.tuleva.onboarding.kyc.ResidenceHistoryRepository;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserService;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
class RequestCountryCheck {

  private final UserService userService;
  private final ResidenceHistoryRepository residenceHistoryRepository;
  private final RedemptionHoldProperties properties;

  private enum Acting {
    FOR_THEMSELVES,
    FOR_ANOTHER_PARTY;

    boolean recentlyDeclared(ResidenceHistory residence, Instant since) {
      return residence.changedSince(since)
          || (residence.firstNamedSince(since) && firstNamingCounts(residence, since));
    }

    private boolean firstNamingCounts(ResidenceHistory residence, Instant since) {
      return this == FOR_ANOTHER_PARTY || residence.declaredAnythingBy(since);
    }
  }

  private record Requester(Acting acting, ResidenceHistory residence) {

    Optional<String> residenceCountryAsOf(Instant moment) {
      return residence.asOf(moment).latestCountry();
    }

    boolean residenceRecentlyDeclared(Instant requestedAt, Duration changedWithin) {
      return acting.recentlyDeclared(residence.asOf(requestedAt), requestedAt.minus(changedWithin));
    }
  }

  Set<CountryFinding> findings(RedemptionRequest request) {
    @Nullable ClientOrigin origin = request.getRequestOrigin();
    if (origin == null) {
      return Set.of();
    }
    Instant requestedAt = request.getRequestedAt();
    Requester requester = requesterOf(request);
    Optional<String> residenceCountry = requester.residenceCountryAsOf(requestedAt);
    Optional<String> requestCountry = origin.knownCountry();

    Set<CountryFinding> findings = EnumSet.noneOf(CountryFinding.class);
    if (residenceCountry.isEmpty()) {
      findings.add(RESIDENCE_UNKNOWN);
    }
    if (requestCountry.isEmpty()) {
      findings.add(REQUEST_COUNTRY_UNKNOWN);
    }
    if (residenceCountry.isPresent()
        && requestCountry.isPresent()
        && !residenceCountry.equals(requestCountry)) {
      findings.add(REQUESTED_FROM_ANOTHER_COUNTRY);
    }
    if (requester.residenceRecentlyDeclared(requestedAt, properties.residenceChangedWithin())) {
      findings.add(RESIDENCE_RECENTLY_CHANGED);
    }
    if (!findings.isEmpty()) {
      log.info(
          "Redemption request country does not confirm the requester's residence: id={},"
              + " userId={}, acting={}, requestCountry={}, residenceCountry={}, findings={}",
          request.getId(),
          request.getUserId(),
          requester.acting(),
          origin.country(),
          residenceCountry.orElse(null),
          findings);
    }
    return findings;
  }

  private Requester requesterOf(RedemptionRequest request) {
    ResidenceHistory own = residenceHistoryRepository.findByUserId(request.getUserId());
    return switch (request.getPartyId().type()) {
      case LEGAL_ENTITY -> new Requester(Acting.FOR_ANOTHER_PARTY, own);
      case PERSON -> personRequester(request, own);
    };
  }

  private Requester personRequester(RedemptionRequest request, ResidenceHistory own) {
    Long partyUserId = partyUserId(request);
    if (partyUserId.equals(request.getUserId())) {
      return new Requester(Acting.FOR_THEMSELVES, own);
    }
    return new Requester(
        Acting.FOR_ANOTHER_PARTY, own.orElse(residenceHistoryRepository.findByUserId(partyUserId)));
  }

  private Long partyUserId(RedemptionRequest request) {
    return userService
        .findByPersonalCode(request.getPartyId().code())
        .map(User::getIdOrThrow)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Redemption party user not found: party=" + request.getPartyId()));
  }
}
