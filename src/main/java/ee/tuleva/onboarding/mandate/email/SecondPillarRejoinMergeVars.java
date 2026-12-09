package ee.tuleva.onboarding.mandate.email;

import static ee.tuleva.onboarding.mandate.MandateType.PAYMENT_RATE_CHANGE;
import static ee.tuleva.onboarding.mandate.MandateType.REJOIN;
import static ee.tuleva.onboarding.mandate.MandateType.SELECTION;
import static ee.tuleva.onboarding.paymentrate.SecondPillarPaymentRateService.DEFAULT_SECOND_PILLAR_PAYMENT_RATE;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.deadline.MandateDeadlines;
import ee.tuleva.onboarding.deadline.MandateDeadlinesService;
import ee.tuleva.onboarding.fund.Fund;
import ee.tuleva.onboarding.fund.FundRepository;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.MandateType;
import ee.tuleva.onboarding.mandate.batch.MandateBatch;
import ee.tuleva.onboarding.nudge.PensionRegistry;
import ee.tuleva.onboarding.nudge.PensionRegistrySnapshot;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import ee.tuleva.onboarding.user.User;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class SecondPillarRejoinMergeVars {

  private final MandateDeadlinesService mandateDeadlinesService;
  private final FundRepository fundRepository;
  private final PensionRegistry pensionRegistry;

  Map<String, Object> of(User user, MandateBatch mandateBatch, Locale locale) {
    var deadlines =
        mandateDeadlinesService.getDeadlines(
            dateSentToPensionikeskus(rejoinMandateOf(mandateBatch)));
    var mergeVars = new HashMap<String, Object>();
    mergeVars.putAll(getRejoinMergeVars(mandateBatch, deadlines, locale));
    mergeVars.putAll(getRejoinFundMergeVars(user, mandateBatch, locale));
    mergeVars.putAll(getRejoinPaymentRateMergeVars(user, mandateBatch, deadlines, locale));
    return mergeVars;
  }

  private Map<String, Object> getRejoinMergeVars(
      MandateBatch mandateBatch, MandateDeadlines deadlines, Locale locale) {
    var dateFormat = dateFormatIn(locale);
    return Map.of(
        "contributionStartDate",
        deadlines.getSecondPillarRejoinContributionStartDate().format(dateFormat),
        "cancellationDeadline",
        deadlines.getSecondPillarRejoinDeadlineDate().format(dateFormat),
        "paymentRateChange",
        contains(mandateBatch, PAYMENT_RATE_CHANGE),
        "fundSelection",
        contains(mandateBatch, SELECTION));
  }

  private Map<String, Object> getRejoinFundMergeVars(
      User user, MandateBatch mandateBatch, Locale locale) {
    var mergeVars = new HashMap<String, Object>();
    var selectedFund = selectedFundOf(mandateBatch);
    var selectedOtherFund = selectedFund.filter(fund -> !fund.isOwnFund());
    mergeVars.put("selectedTulevaStockFund", selectedFund.filter(isTulevaFund(TUK75)).isPresent());
    mergeVars.put("selectedTulevaBondFund", selectedFund.filter(isTulevaFund(TUK00)).isPresent());
    mergeVars.put("selectedOtherFund", selectedOtherFund.isPresent());
    var keptTulevaFund =
        selectedFund.isPresent() ? Optional.<TulevaFund>empty() : tulevaFundOnFile(user);
    mergeVars.put("keptTulevaStockFund", keptTulevaFund.filter(TUK75::equals).isPresent());
    mergeVars.put("keptTulevaBondFund", keptTulevaFund.filter(TUK00::equals).isPresent());
    selectedOtherFund.ifPresent(fund -> mergeVars.put("selectedFundName", fund.getName(locale)));
    return mergeVars;
  }

  private Optional<TulevaFund> tulevaFundOnFile(User user) {
    return pensionRegistry
        .snapshotFor(user.getPersonalCode())
        .map(PensionRegistrySnapshot::secondPillarContributionTulevaFund);
  }

  private Optional<Fund> selectedFundOf(MandateBatch mandateBatch) {
    return mandateBatch.getMandates().stream()
        .filter(mandate -> mandate.getMandateType() == SELECTION)
        .flatMap(mandate -> mandate.getFutureContributionFundIsin().stream())
        .findFirst()
        .map(this::fundOf);
  }

  private Fund fundOf(String isin) {
    Fund fund = fundRepository.findByIsin(isin);
    if (fund == null) {
      throw new IllegalStateException("Rejoin selection fund not found: isin=" + isin);
    }
    return fund;
  }

  private static Predicate<Fund> isTulevaFund(TulevaFund tulevaFund) {
    return fund -> tulevaFund.getIsin().equals(fund.getIsin());
  }

  private Map<String, Object> getRejoinPaymentRateMergeVars(
      User user, MandateBatch mandateBatch, MandateDeadlines deadlines, Locale locale) {
    LocalDate contributionStart = deadlines.getSecondPillarRejoinContributionStartDate();
    int paymentRateOnRestart =
        paymentRateOnFileOn(user, contributionStart).orElse(DEFAULT_SECOND_PILLAR_PAYMENT_RATE);
    Optional<PaymentRateChange> paymentRateChange =
        paymentRateFiledIn(mandateBatch)
            .map(rate -> new PaymentRateChange(rate, deadlines.getPaymentRateFulfillmentDate()))
            .or(() -> pendingPaymentRateChangeOnFile(user));
    int paymentRate = paymentRateChange.map(PaymentRateChange::rate).orElse(paymentRateOnRestart);
    return paymentRateChange
        .filter(change -> change.from().isAfter(contributionStart))
        .filter(change -> change.rate() != paymentRateOnRestart)
        .<Map<String, Object>>map(
            change ->
                Map.of(
                    "paymentRate",
                    paymentRate,
                    "paymentRateFulfillmentDate",
                    change.from().format(inflectionFreeDateFormatIn(locale)),
                    "paymentRateBeforeChange",
                    paymentRateOnRestart))
        .orElse(Map.of("paymentRate", paymentRate));
  }

  private record PaymentRateChange(int rate, LocalDate from) {}

  private static Optional<Integer> paymentRateFiledIn(MandateBatch mandateBatch) {
    return mandateBatch.getMandates().stream()
        .filter(mandate -> mandate.getMandateType() == PAYMENT_RATE_CHANGE)
        .map(Mandate::getPaymentRate)
        .filter(Objects::nonNull)
        .map(BigDecimal::intValueExact)
        .findFirst();
  }

  private Optional<PaymentRateChange> pendingPaymentRateChangeOnFile(User user) {
    return pensionRegistry
        .snapshotFor(user.getPersonalCode())
        .flatMap(SecondPillarRejoinMergeVars::pendingPaymentRateChange);
  }

  private static Optional<PaymentRateChange> pendingPaymentRateChange(
      PensionRegistrySnapshot snapshot) {
    Integer pendingRate = snapshot.secondPillarPaymentRate();
    LocalDate pendingFrom = snapshot.secondPillarPendingPaymentRateFrom();
    if (pendingRate == null || pendingFrom == null) {
      return Optional.empty();
    }
    return Optional.of(new PaymentRateChange(pendingRate, pendingFrom));
  }

  private Optional<Integer> paymentRateOnFileOn(User user, LocalDate day) {
    return pensionRegistry
        .snapshotFor(user.getPersonalCode())
        .map(snapshot -> snapshot.secondPillarPaymentRateOn(day));
  }

  private static boolean contains(MandateBatch mandateBatch, MandateType mandateType) {
    return mandateBatch.getMandates().stream()
        .anyMatch(mandate -> mandate.getMandateType() == mandateType);
  }

  private static Mandate rejoinMandateOf(MandateBatch mandateBatch) {
    return mandateBatch.getMandates().stream()
        .filter(mandate -> mandate.getMandateType() == REJOIN)
        .findFirst()
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Rejoin batch has no rejoin mandate: mandateBatchId=" + mandateBatch.getId()));
  }

  private static Instant dateSentToPensionikeskus(Mandate rejoin) {
    return requireNonNull(
        rejoin.getCreatedDate(),
        "Rejoin mandate has no document date: mandateId=" + rejoin.getId());
  }

  private static DateTimeFormatter inflectionFreeDateFormatIn(Locale locale) {
    return "et".equals(locale.getLanguage())
        ? DateTimeFormatter.ofPattern("dd.MM.yyyy")
        : dateFormatIn(locale);
  }

  private static DateTimeFormatter dateFormatIn(Locale locale) {
    return "et".equals(locale.getLanguage())
        ? DateTimeFormatter.ofPattern("d.\u00A0MMMM yyyy", Locale.of("et"))
        : DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);
  }
}
