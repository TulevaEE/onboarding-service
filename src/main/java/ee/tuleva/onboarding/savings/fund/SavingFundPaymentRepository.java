package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.*;
import static java.time.temporal.ChronoUnit.DAYS;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.currency.Currency;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import ee.tuleva.onboarding.savings.SavingFundPayment.Status;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Slf4j
@RequiredArgsConstructor
public class SavingFundPaymentRepository {
  private final NamedParameterJdbcTemplate jdbcTemplate;
  private final Clock clock;

  public Optional<SavingFundPayment> findById(UUID id) {
    var result =
        jdbcTemplate.query(
            "select * from saving_fund_payment where id=:id", Map.of("id", id), this::rowMapper);
    return result.isEmpty() ? Optional.empty() : Optional.of(result.getFirst());
  }

  public List<SavingFundPayment> findAllById(Collection<UUID> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    return jdbcTemplate.query(
        "select * from saving_fund_payment where id in (:ids)",
        Map.of("ids", ids),
        this::rowMapper);
  }

  public UUID savePaymentData(SavingFundPayment payment) {
    var id = UUID.randomUUID();
    var parameters =
        createParameters(payment).addValue("id", id).addValue("status", CREATED.name());

    jdbcTemplate.update(
        """
      insert into saving_fund_payment (id, external_id, end_to_end_id, amount, currency, description, remitter_iban, remitter_id_code, remitter_name, beneficiary_iban, beneficiary_id_code, beneficiary_name, received_before, status)
      values (:id, :external_id, :end_to_end_id, :amount, :currency, :description, :remitter_iban, :remitter_id_code, :remitter_name, :beneficiary_iban, :beneficiary_id_code, :beneficiary_name, :received_before, :status)
      """,
        parameters);

    return id;
  }

  public boolean savePaymentDataOnce(
      UUID internalReference, SavingFundPayment payment, PartyId partyId) {
    var parameters =
        createParameters(payment)
            .addValue("id", UUID.randomUUID())
            .addValue("status", CREATED.name())
            .addValue("internal_reference", internalReference)
            .addValue("party_type", partyId.type().name())
            .addValue("party_code", partyId.code());

    var inserted =
        jdbcTemplate.update(
            """
      insert into saving_fund_payment (id, internal_reference, external_id, end_to_end_id, amount, currency, description, remitter_iban, remitter_id_code, remitter_name, beneficiary_iban, beneficiary_id_code, beneficiary_name, received_before, party_type, party_code, status)
      values (:id, :internal_reference, :external_id, :end_to_end_id, :amount, :currency, :description, :remitter_iban, :remitter_id_code, :remitter_name, :beneficiary_iban, :beneficiary_id_code, :beneficiary_name, :received_before, :party_type, :party_code, :status)
      on conflict do nothing
      """,
            parameters);

    return inserted == 1;
  }

  public void updatePaymentData(UUID paymentId, SavingFundPayment payment) {
    var parameters = createParameters(payment).addValue("id", paymentId);
    jdbcTemplate.update(
        """
        update saving_fund_payment
        set external_id=:external_id, end_to_end_id=:end_to_end_id, amount=:amount, currency=:currency, description=:description, remitter_iban=:remitter_iban, remitter_id_code=:remitter_id_code,
            remitter_name=:remitter_name, beneficiary_iban=:beneficiary_iban, beneficiary_id_code=:beneficiary_id_code, beneficiary_name=:beneficiary_name, received_before=:received_before
        where id=:id
        """,
        parameters);
  }

  public List<SavingFundPayment> findPaymentsWithStatus(Status status) {
    return jdbcTemplate.query(
        "select * from saving_fund_payment where status=:status",
        Map.of("status", status.name()),
        this::rowMapper);
  }

  public List<SavingFundPayment> findStuckPayments(Instant stuckSince, Status... statuses) {
    return jdbcTemplate.query(
        """
        select * from saving_fund_payment
        where status in (:statuses) and status_changed_at < :stuck_since
        order by status_changed_at asc
        """,
        Map.of(
            "statuses",
            Arrays.stream(statuses).map(Enum::name).toList(),
            "stuck_since",
            Timestamp.from(stuckSince)),
        this::rowMapper);
  }

  public List<SavingFundPayment> findVerifiedPaymentsNotReserved(
      Instant receivedBeforeCutoff, Instant verifiedBefore) {
    return jdbcTemplate.query(
        """
        select * from saving_fund_payment
        where status = 'VERIFIED'
          and received_before < :cutoff
          and status_changed_at < :verified_before
          and cancelled_at is null
        order by status_changed_at asc
        """,
        Map.of(
            "cutoff", Timestamp.from(receivedBeforeCutoff),
            "verified_before", Timestamp.from(verifiedBefore)),
        this::rowMapper);
  }

  public List<SavingFundPayment> findUnconfirmedPayments(
      Instant createdAfter, Instant createdBefore) {
    return jdbcTemplate.query(
        """
        select * from saving_fund_payment
        where status = 'CREATED'
          and created_at >= :created_after and created_at < :created_before
          and cancelled_at is null
        order by created_at asc
        """,
        Map.of(
            "created_after", Timestamp.from(createdAfter),
            "created_before", Timestamp.from(createdBefore)),
        this::rowMapper);
  }

  public List<SavingFundPayment> findRecentPayments(String description) {
    return jdbcTemplate.query(
        "select * from saving_fund_payment where description=:description"
            + " and created_at > :recent order by created_at asc",
        Map.of(
            "description", description, "recent", Timestamp.from(clock.instant().minus(30, DAYS))),
        this::rowMapper);
  }

  public boolean existsIssuedPaymentFor(PartyId partyId) {
    return Boolean.TRUE.equals(
        jdbcTemplate.queryForObject(
            """
            select exists(
              select 1 from saving_fund_payment
              where party_type = :party_type and party_code = :party_code
                and status in ('ISSUED', 'PROCESSED'))
            """,
            Map.of("party_type", partyId.type().name(), "party_code", partyId.code()),
            Boolean.class));
  }

  public List<SavingFundPayment> findPayments(PartyId partyId) {
    return jdbcTemplate.query(
        """
        select * from saving_fund_payment where party_type=:party_type and party_code=:party_code order by created_at desc
        """,
        Map.of("party_type", partyId.type().name(), "party_code", partyId.code()),
        this::rowMapper);
  }

  public List<SavingFundPayment> findPaymentsWithStatus(PartyId partyId, Status... statuses) {
    return jdbcTemplate.query(
        """
        select * from saving_fund_payment where party_type=:party_type and party_code=:party_code and status in (:statuses) order by created_at desc
        """,
        Map.of(
            "party_type",
            partyId.type().name(),
            "party_code",
            partyId.code(),
            "statuses",
            Arrays.stream(statuses).map(Enum::name).toList()),
        this::rowMapper);
  }

  public List<String> findWithdrawableIbans(PartyId partyId) {
    return jdbcTemplate.query(
        """
            SELECT DISTINCT remitter_iban
            FROM saving_fund_payment
            WHERE party_type = :party_type AND party_code = :party_code
              AND remitter_id_code = :party_code
              AND status IN (:statuses)
              AND amount > 0
              AND remitter_iban IS NOT NULL
            ORDER BY remitter_iban
            """,
        Map.of(
            "party_type",
            partyId.type().name(),
            "party_code",
            partyId.code(),
            "statuses",
            List.of(RESERVED.name(), ISSUED.name(), PROCESSED.name())),
        (rs, _) -> rs.getString("remitter_iban"));
  }

  public Optional<String> findRemitterNameByIban(PartyId partyId, String iban) {
    var results =
        jdbcTemplate.query(
            """
            SELECT remitter_name
            FROM saving_fund_payment
            WHERE party_type = :party_type AND party_code = :party_code
              AND remitter_iban = :iban
              AND status IN (:statuses)
              AND amount > 0
            ORDER BY created_at DESC
            LIMIT 1
            """,
            Map.of(
                "party_type",
                partyId.type().name(),
                "party_code",
                partyId.code(),
                "iban",
                iban,
                "statuses",
                List.of(RESERVED.name(), ISSUED.name(), PROCESSED.name())),
            (rs, _) -> rs.getString("remitter_name"));
    return results.isEmpty() ? Optional.empty() : Optional.ofNullable(results.getFirst());
  }

  public Optional<SavingFundPayment> findByExternalId(String externalId) {
    var result =
        jdbcTemplate.query(
            """
        select * from saving_fund_payment where external_id=:external_id
        """,
            Map.of("external_id", externalId),
            this::rowMapper);
    return result.isEmpty()
        ? Optional.empty()
        : Optional.of(
            result.getFirst()); // Guaranteed at most 1 by UNIQUE constraint on external_id
  }

  public List<SavingFundPayment> findAll() {
    return jdbcTemplate.query("select * from saving_fund_payment", this::rowMapper);
  }

  public Optional<SavingFundPayment> findOriginalPaymentForReturn(@Nullable String endToEndId) {
    if (endToEndId == null || endToEndId.length() != 32) {
      return Optional.empty();
    }
    var originalPaymentId = toUuid(endToEndId);
    if (originalPaymentId == null) {
      return Optional.empty();
    }
    return findById(originalPaymentId)
        .filter(
            payment ->
                Set.of(CREATED, RECEIVED, VERIFIED, TO_BE_RETURNED, RETURNED)
                    .contains(payment.getStatus()));
  }

  public List<SavingFundPayment> findUnmatchedOutgoingReturns(String remitterIban) {
    return jdbcTemplate.query(
        """
        select * from saving_fund_payment
        where status = 'PROCESSED'
          and amount < 0
          and remitter_iban = :remitter_iban
          and not (remitter_name = beneficiary_name)
        """,
        Map.of("remitter_iban", remitterIban),
        this::rowMapper);
  }

  public Optional<SavingFundPayment> findOriginalPaymentByIbanAndAmount(
      String beneficiaryIban, BigDecimal returnAmount, String receivingIban) {
    var results =
        jdbcTemplate.query(
            """
            SELECT * FROM saving_fund_payment
            WHERE remitter_iban = :iban
              AND beneficiary_iban = :receiving_iban
              AND amount = :amount
              AND status IN (:statuses)
            ORDER BY created_at DESC
            LIMIT 1
            """,
            Map.of(
                "iban",
                beneficiaryIban,
                "receiving_iban",
                receivingIban,
                "amount",
                returnAmount.negate(),
                "statuses",
                List.of(
                    CREATED.name(),
                    RECEIVED.name(),
                    VERIFIED.name(),
                    TO_BE_RETURNED.name(),
                    RETURNED.name())),
            this::rowMapper);
    return results.isEmpty() ? Optional.empty() : Optional.of(results.getFirst());
  }

  private @Nullable UUID toUuid(String endToEndId) {
    try {
      return UUID.fromString(
          endToEndId.substring(0, 8)
              + "-"
              + endToEndId.substring(8, 12)
              + "-"
              + endToEndId.substring(12, 16)
              + "-"
              + endToEndId.substring(16, 20)
              + "-"
              + endToEndId.substring(20, 32));
    } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
      return null;
    }
  }

  private SavingFundPayment rowMapper(ResultSet rs, int ignored) throws SQLException {
    UUID id = UUID.fromString(requireNonNull(rs.getString("id")));
    return SavingFundPayment.builder()
        .id(id)
        .partyId(mapParty(rs))
        .externalId(rs.getString("external_id"))
        .endToEndId(rs.getString("end_to_end_id"))
        .amount(rs.getBigDecimal("amount"))
        .currency(Currency.valueOf(rs.getString("currency")))
        .description(rs.getString("description"))
        .remitterIban(rs.getString("remitter_iban"))
        .remitterIdCode(rs.getString("remitter_id_code"))
        .remitterName(rs.getString("remitter_name"))
        .beneficiaryIban(rs.getString("beneficiary_iban"))
        .beneficiaryIdCode(rs.getString("beneficiary_id_code"))
        .beneficiaryName(rs.getString("beneficiary_name"))
        .status(Status.valueOf(rs.getString("status")))
        .createdAt(
            requireNonNull(
                instant(rs, "created_at"), "Missing value: column=created_at, paymentId=" + id))
        .receivedBefore(instant(rs, "received_before"))
        .statusChangedAt(instant(rs, "status_changed_at"))
        .cancelledAt(instant(rs, "cancelled_at"))
        .returnReason(rs.getString("return_reason"))
        .thirdPartyDeposit(nullableBoolean(rs, "third_party_deposit"))
        .build();
  }

  private @Nullable Boolean nullableBoolean(ResultSet rs, String column) throws SQLException {
    var value = rs.getBoolean(column);
    return rs.wasNull() ? null : value;
  }

  private @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
    var timestamp = rs.getTimestamp(column);
    return timestamp != null ? timestamp.toInstant() : null;
  }

  private @Nullable PartyId mapParty(ResultSet rs) throws SQLException {
    var type = rs.getString("party_type");
    var code = rs.getString("party_code");
    return type != null && code != null ? new PartyId(PartyId.Type.valueOf(type), code) : null;
  }

  private MapSqlParameterSource createParameters(SavingFundPayment payment) {
    return new MapSqlParameterSource()
        .addValue("external_id", payment.getExternalId())
        .addValue("end_to_end_id", payment.getEndToEndId())
        .addValue("amount", payment.getAmount())
        .addValue("currency", payment.getCurrency().name())
        .addValue("description", payment.getDescription())
        .addValue("remitter_iban", payment.getRemitterIban())
        .addValue("remitter_id_code", payment.getRemitterIdCode())
        .addValue("remitter_name", payment.getRemitterName())
        .addValue("beneficiary_iban", payment.getBeneficiaryIban())
        .addValue("beneficiary_id_code", payment.getBeneficiaryIdCode())
        .addValue("beneficiary_name", payment.getBeneficiaryName())
        .addValue(
            "received_before",
            payment.getReceivedBefore() != null
                ? Timestamp.from(payment.getReceivedBefore())
                : null);
  }

  public void changeStatus(UUID paymentId, Status newStatus) {
    var currentStatus = getAndLockCurrentStatus(paymentId);
    var allowedTransitions =
        Map.of(
            CREATED, Set.of(RECEIVED, PROCESSED, TO_BE_RETURNED),
            RECEIVED, Set.of(VERIFIED, FROZEN, TO_BE_RETURNED),
            VERIFIED, Set.of(RESERVED, TO_BE_RETURNED),
            RESERVED, Set.of(ISSUED),
            ISSUED, Set.of(PROCESSED),
            PROCESSED, Set.of(),
            FROZEN, Set.of(),
            TO_BE_RETURNED, Set.of(RETURNED, FROZEN),
            RETURNED, Set.of());
    if (!allowedTransitions.getOrDefault(currentStatus, Set.of()).contains(newStatus))
      throw new IllegalStateException(
          "Payment status transition " + currentStatus + " to " + newStatus + " is not allowed");
    log.info("SavingFundPayment {} status change: {} -> {}", paymentId, currentStatus, newStatus);
    jdbcTemplate.update(
        "UPDATE saving_fund_payment SET status=:status, status_changed_at=NOW() WHERE id=:id",
        Map.of("id", paymentId, "status", newStatus.name()));
  }

  public void attachParty(UUID paymentId, PartyId partyId) {
    attachParty(paymentId, partyId, null);
  }

  public void attachParty(UUID paymentId, PartyId partyId, @Nullable Boolean thirdPartyDeposit) {
    var currentStatus = getAndLockCurrentStatus(paymentId);
    if (!Set.of(CREATED, RECEIVED).contains(currentStatus))
      throw new IllegalStateException(
          "Attaching party is not allowed when payment is " + currentStatus);
    var parameters =
        new MapSqlParameterSource()
            .addValue("id", paymentId)
            .addValue("party_type", partyId.type().name())
            .addValue("party_code", partyId.code())
            .addValue("third_party_deposit", thirdPartyDeposit);
    jdbcTemplate.update(
        "UPDATE saving_fund_payment SET party_type=:party_type, party_code=:party_code,"
            + " third_party_deposit=:third_party_deposit WHERE id=:id",
        parameters);
  }

  public void attributeManually(UUID paymentId, PartyId partyId) {
    var currentStatus = getAndLockCurrentStatus(paymentId);
    if (!Set.of(TO_BE_RETURNED, RETURNED).contains(currentStatus))
      throw new IllegalStateException(
          "Manual attribution is not allowed when payment is " + currentStatus);
    log.info(
        "SavingFundPayment {} manually attributed to party {} {}: {} -> VERIFIED",
        paymentId,
        partyId.type(),
        partyId.code(),
        currentStatus);
    jdbcTemplate.update(
        "UPDATE saving_fund_payment SET party_type=:party_type, party_code=:party_code, status=:status, status_changed_at=NOW() WHERE id=:id",
        Map.of(
            "id", paymentId,
            "party_type", partyId.type().name(),
            "party_code", partyId.code(),
            "status", VERIFIED.name()));
  }

  public void recordPayerNameScreening(UUID paymentId, PaymentAcceptance.Screening screening) {
    jdbcTemplate.update(
        "UPDATE saving_fund_payment SET payer_name_screening=:screening WHERE id=:id",
        Map.of("id", paymentId, "screening", screening.name()));
  }

  public void addReturnReason(UUID paymentId, String reason) {
    jdbcTemplate.update(
        "UPDATE saving_fund_payment SET return_reason=:reason WHERE id=:id",
        Map.of("id", paymentId, "reason", reason));
  }

  public void cancel(UUID paymentId, String reason) {
    var current = getAndLockCancellationState(paymentId);
    if (current.cancelled()) {
      throw new PaymentCancellationRefusedException(
          "Payment already cancelled: paymentId=" + paymentId);
    }
    if (!Set.of(CREATED, RECEIVED, VERIFIED).contains(current.status())) {
      throw new PaymentCancellationRefusedException(
          "Cancellation not allowed: paymentId=" + paymentId + ", status=" + current.status());
    }
    jdbcTemplate.update(
        "UPDATE saving_fund_payment SET cancelled_at=NOW(), return_reason=:reason WHERE id=:id",
        Map.of("id", paymentId, "reason", reason));
  }

  private record CancellationState(Status status, boolean cancelled) {}

  private CancellationState getAndLockCancellationState(UUID paymentId) {
    return requireNonNull(
        jdbcTemplate.queryForObject(
            "select status, cancelled_at from saving_fund_payment where id=:id for update",
            Map.of("id", paymentId),
            (rs, rowNum) ->
                new CancellationState(
                    Status.valueOf(rs.getString("status")),
                    rs.getTimestamp("cancelled_at") != null)),
        "Missing payment: paymentId=" + paymentId);
  }

  private Status getAndLockCurrentStatus(UUID paymentId) {
    return requireNonNull(
        jdbcTemplate.queryForObject(
            "select status from saving_fund_payment where id=:id for update",
            Map.of("id", paymentId),
            Status.class),
        "Missing payment: paymentId=" + paymentId);
  }
}
