package ee.tuleva.onboarding.analytics.leavers;

import static ee.tuleva.onboarding.notification.email.EmailType.SECOND_PILLAR_LEAVERS;

import ee.tuleva.onboarding.deadline.MandateDeadlinesService;
import ee.tuleva.onboarding.notification.email.EmailType;
import ee.tuleva.onboarding.notification.email.auto.AutoEmailRepository;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ExchangeTransactionLeaversRepository
    implements AutoEmailRepository<ExchangeTransactionLeaver> {

  private static final DateTimeFormatter ESTONIAN_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

  private final JdbcClient jdbcClient;
  private final MandateDeadlinesService mandateDeadlinesService;

  @Override
  public List<ExchangeTransactionLeaver> fetch(LocalDate startDate, LocalDate endDate) {
    String sql =
        """
        SELECT
            et.security_from AS "currentFund",
            et.security_to AS "newFund",
            et.code AS "personalCode",
            et.first_name AS "firstName",
            et.name AS "lastName",
            et.unit_amount AS "shareAmount",
            et.percentage AS "sharePercentage",
            et.reporting_date AS "reportingDate",
            et.date_created AS "dateCreated",
            fund.ongoing_charges_figure AS "fundOngoingChargesFigure",
            fund.name_estonian AS "fundNameEstonian",
            mcmp.email AS "email",
            mcmp.keel AS "language",
            MAX(em.created_date) AS "lastEmailSentDate",
            em.type
        FROM
            public.exchange_transaction et
        LEFT JOIN
            public.fund fund ON et.security_to = fund.isin
        LEFT JOIN
            analytics.mv_crm_mailchimp mcmp ON et.code = mcmp.isikukood
        LEFT JOIN
            public.email em ON et.code = em.personal_code
            AND em.type = '%s'
        WHERE
            et.date_created >= :startDate AND
            et.date_created <= :endDate AND
            et.reporting_date = (SELECT MAX(reporting_date) FROM public.exchange_transaction) AND
            (et.security_from = 'EE3600109435' OR et.security_from = 'EE3600109443') AND
            et.security_to <> 'EE3600109435' AND
            et.security_to <> 'EE3600109443' AND
            fund.ongoing_charges_figure >= 0.003 AND
            mcmp.email IS NOT NULL AND TRIM(mcmp.email) <> '' AND
            (mcmp.keel = 'ENG' OR mcmp.keel = 'EST') AND
            et.percentage >= 10
        GROUP BY
            et.security_from, et.security_to, et.code, et.first_name, et.name,
            et.unit_amount, et.percentage, et.reporting_date, et.date_created,
            fund.ongoing_charges_figure, fund.name_estonian,
            mcmp.email, mcmp.keel, em.type
        ORDER BY et.code;
        """
            .formatted(getEmailType());

    return jdbcClient
        .sql(sql)
        .param("startDate", startDate)
        .param("endDate", endDate)
        .query(ExchangeTransactionLeaver.class)
        .list()
        .stream()
        .map(Objects::requireNonNull)
        .filter(this::canStillCancelApplication)
        .toList();
  }

  private boolean canStillCancelApplication(ExchangeTransactionLeaver leaver) {
    return mandateDeadlinesService.canStillCancelTransferMandate(leaver.reportingDate());
  }

  @Override
  public EmailType getEmailType() {
    return SECOND_PILLAR_LEAVERS;
  }

  @Override
  public Map<String, String> getEmailProperties(ExchangeTransactionLeaver leaver) {
    var deadline =
        mandateDeadlinesService.getTransferMandateCancellationDeadline(leaver.reportingDate());
    return Map.of("cancellation_deadline", deadline.format(ESTONIAN_DATE));
  }
}
