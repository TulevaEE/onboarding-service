package ee.tuleva.onboarding.investment.transaction;

import static java.util.stream.Collectors.toMap;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.FORBIDDEN;

import ee.tuleva.onboarding.investment.transaction.Actor.StatementOperator;
import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmail;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@NullMarked
record DashboardSend(
    StatementOperator operator,
    String confirmedFingerprint,
    int packageNumber,
    Map<OrderEmail, String> emailTexts,
    DashboardConfirmations confirmations) {

  private static final int FIRST_PACKAGE = 1;

  DashboardSend {
    emailTexts = Map.copyOf(emailTexts);
  }

  static DashboardSend of(SendTransactionBatchesRequest request, StatementOperator operator) {
    String fingerprint = request.confirmedFingerprint();
    DashboardConfirmations confirmations = request.confirmations();
    if (fingerprint == null || confirmations == null) {
      throw new ResponseStatusException(
          BAD_REQUEST,
          "A send the dashboard signed names the fingerprint it confirmed and its two"
              + " confirmations: operatorStatementId="
              + operator.jti());
    }
    requireTheSecondOfTwoConfirmers(confirmations, operator);
    Integer packageNumber = request.packageNumber();
    Map<OrderEmail, String> emailTexts = request.emailTexts();
    return new DashboardSend(
        operator,
        fingerprint,
        packageNumber == null ? FIRST_PACKAGE : packageNumber,
        emailTexts == null ? Map.of() : emailTexts,
        confirmations);
  }

  private static void requireTheSecondOfTwoConfirmers(
      DashboardConfirmations confirmations, StatementOperator operator) {
    if (!confirmations.secondIsBy(operator.email())) {
      throw forbidden("The person sending is not the dashboard's second confirmer", operator);
    }
    if (confirmations.givenByOnePerson()) {
      throw forbidden("One person gave both of the dashboard's confirmations", operator);
    }
  }

  DayFilesFingerprint fingerprint() {
    return new DayFilesFingerprint(confirmedFingerprint);
  }

  OrderSender sender() {
    return operator.sender();
  }

  OrderSender requireAllowedToSend(TransactionBatch batch, Long reviewedVersion) {
    TwoConfirmationsRule.requireTheReviewedVersion(batch, reviewedVersion, operator.loggedAs());
    return sender();
  }

  DashboardPackage dashboardPackage() {
    return new DashboardPackage(
        confirmations.packageId(),
        confirmations.packageVersion(),
        confirmations.first().email(),
        operator.jti());
  }

  Map<String, Object> evidence() {
    Map<String, Object> evidence = new LinkedHashMap<>(confirmations.evidence());
    evidence.put("operatorStatementId", operator.jti());
    evidence.put("confirmedFingerprint", confirmedFingerprint);
    evidence.put(
        "emailTexts",
        emailTexts.entrySet().stream()
            .collect(
                toMap(
                    entry -> entry.getKey().name(),
                    Map.Entry::getValue,
                    (first, second) -> first,
                    TreeMap::new)));
    return evidence;
  }

  private static ResponseStatusException forbidden(String reason, StatementOperator operator) {
    String message = reason + ": operatorStatementId=" + operator.jti();
    log.warn("Dashboard send refused: {}", message);
    return new ResponseStatusException(FORBIDDEN, message);
  }
}
