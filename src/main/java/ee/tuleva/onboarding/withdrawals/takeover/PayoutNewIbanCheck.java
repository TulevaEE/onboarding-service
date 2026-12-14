package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.iban.IbanValidator.canonicalize;
import static ee.tuleva.onboarding.iban.IbanValidator.isValid;
import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static java.time.temporal.ChronoUnit.MICROS;
import static java.util.Comparator.naturalOrder;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.SavingsFundIbans;
import ee.tuleva.onboarding.withdrawals.takeover.MandateBatchTakeoverCheck.MandateBatchTakeoverCheckBuilder;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class PayoutNewIbanCheck implements PayoutSignalCheck {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");

  private final EarlierPayoutIbans earlierPayoutIbans;
  private final SavingsFundIbans savingsFundIbans;
  private final ThirdPillarTransactionIbans thirdPillarTransactionIbans;
  private final PayoutTakeoverProperties properties;

  record NewIbanMeasurement(Map<Long, PayoutIbanSighting> sightingsByMandateId, boolean fires)
      implements SignalMeasurement {

    @Override
    public void recordIn(MandateBatchTakeoverCheckBuilder row) {
      row.payoutIbanSightings(sightingsByMandateId);
    }
  }

  private record Sighting(String iban, Instant seenFrom, Instant seenBy) {

    static Sighting at(String iban, Instant seenAt) {
      return new Sighting(iban, seenAt, seenAt);
    }

    static Sighting on(String iban, LocalDate day) {
      return new Sighting(iban, startInTallinn(day), lastPostgresMicrosecondInTallinn(day));
    }

    Sighting orEarlier(Sighting other) {
      return new Sighting(
          iban, earlier(seenFrom, other.seenFrom()), earlier(seenBy, other.seenBy()));
    }
  }

  @Override
  public NewIbanMeasurement measure(SignedPayoutBatch batch) {
    Map<String, Sighting> firstSightingByIban = firstSightingByIban(batch);
    Map<Long, PayoutIbanSighting> sightings = new TreeMap<>();
    batch
        .payoutIbanByMandateId()
        .forEach(
            (mandateId, iban) ->
                sightings.put(mandateId, sighting(canonicalize(iban), firstSightingByIban)));
    Instant newSince = batch.signedAt().minus(properties.newIbanWithin());
    return new NewIbanMeasurement(
        sightings, sightings.values().stream().anyMatch(sighting -> sighting.isNewSince(newSince)));
  }

  private static PayoutIbanSighting sighting(
      String payoutIban, Map<String, Sighting> firstSightingByIban) {
    @Nullable Sighting payoutIbanSighting = firstSightingByIban.get(payoutIban);
    @Nullable Instant otherFirstSeen =
        firstSightingByIban.entrySet().stream()
            .filter(seen -> !seen.getKey().equals(payoutIban))
            .map(seen -> seen.getValue().seenBy())
            .min(naturalOrder())
            .orElse(null);
    return new PayoutIbanSighting(
        payoutIbanSighting == null ? null : payoutIbanSighting.seenFrom(), otherFirstSeen);
  }

  private Map<String, Sighting> firstSightingByIban(SignedPayoutBatch batch) {
    return Stream.of(
            earlierPayoutIbans.acceptedBefore(batch.userId(), batch.signedAt()).stream()
                .map(payout -> Sighting.at(payout.iban(), payout.sentAt())),
            savingsFundIbans
                .seenUntil(new PartyId(PERSON, batch.personalCode()), batch.signedAt())
                .stream()
                .map(seen -> Sighting.at(seen.iban(), seen.firstSeenAt())),
            thirdPillarTransactionIbans
                .seenBefore(batch.personalCode(), LocalDate.ofInstant(batch.signedAt(), TALLINN))
                .stream()
                .map(seen -> Sighting.on(seen.iban(), seen.firstSeenOn())))
        .flatMap(identity())
        .filter(sighting -> isValid(sighting.iban()))
        .collect(toMap(sighting -> canonicalize(sighting.iban()), identity(), Sighting::orEarlier));
  }

  private static Instant startInTallinn(LocalDate day) {
    return day.atStartOfDay(TALLINN).toInstant();
  }

  private static Instant lastPostgresMicrosecondInTallinn(LocalDate day) {
    return startInTallinn(day.plusDays(1)).minus(1, MICROS);
  }

  private static Instant earlier(Instant one, Instant other) {
    return one.isBefore(other) ? one : other;
  }
}
