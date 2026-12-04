package ee.tuleva.onboarding.savings.fund.report;

import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RESERVED;
import static ee.tuleva.onboarding.savings.TradeDay.SISEKORD_16_P_1_1_3_ORDER_CUTOFF;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.VERIFIED;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValueQueries;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.savings.fund.SavingFundPaymentRepository;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class TrusteeReportReadiness {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");

  private final FundValueQueries fundValueQueries;
  private final SavingFundPaymentRepository paymentRepository;
  private final RedemptionRequestRepository redemptionRequestRepository;
  private final PublicHolidays publicHolidays;

  Optional<String> whatIsMissing(LocalDate reportDate) {
    LocalDate dealingDay = publicHolidays.previousWorkingDay(reportDate);
    Instant cutoff =
        ZonedDateTime.of(dealingDay, SISEKORD_16_P_1_1_3_ORDER_CUTOFF, TALLINN).toInstant();
    return navNotPublic(dealingDay)
        .or(() -> paymentsNotIssued(dealingDay, cutoff))
        .or(() -> redemptionsNotPriced(dealingDay, cutoff));
  }

  private Optional<String> navNotPublic(LocalDate dealingDay) {
    if (fundValueQueries.getValueForDate(TKF100.getIsin(), dealingDay).isPresent()) {
      return Optional.empty();
    }
    return Optional.of("the TKF100 NAV of %s is not in index_values".formatted(dealingDay));
  }

  private Optional<String> paymentsNotIssued(LocalDate dealingDay, Instant cutoff) {
    long notIssued =
        paymentRepository.findPaymentsWithStatus(RESERVED).stream()
            .filter(
                payment ->
                    payment.getReceivedBefore() != null
                        && payment.getReceivedBefore().isBefore(cutoff))
            .count();
    if (notIssued == 0) {
      return Optional.empty();
    }
    return Optional.of(
        "%d payment(s) from before the %s cutoff not issued yet".formatted(notIssued, dealingDay));
  }

  private Optional<String> redemptionsNotPriced(LocalDate dealingDay, Instant cutoff) {
    int notPriced = redemptionRequestRepository.findAcceptedBefore(VERIFIED, cutoff).size();
    if (notPriced == 0) {
      return Optional.empty();
    }
    return Optional.of(
        "%d redemption(s) from before the %s cutoff not priced yet"
            .formatted(notPriced, dealingDay));
  }
}
