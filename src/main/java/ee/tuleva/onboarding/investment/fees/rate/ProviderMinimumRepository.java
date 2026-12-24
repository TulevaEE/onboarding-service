package ee.tuleva.onboarding.investment.fees.rate;

import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class ProviderMinimumRepository {

  private final JdbcClient jdbcClient;

  Optional<ProviderMinimum> inForceOn(long providerAgreementId, LocalDate day) {
    return jdbcClient
        .sql(
            """
            SELECT minimum_volume, minimum_volume_currency
            FROM investment_provider_agreement_version
            WHERE provider_agreement_id = :providerAgreementId
              AND valid_from <= :day
              AND (valid_to IS NULL OR valid_to >= :day)
            ORDER BY valid_from DESC
            LIMIT 1
            """)
        .param("providerAgreementId", providerAgreementId)
        .param("day", day)
        .query(ProviderMinimumRepository::minimumOf)
        .optional()
        .flatMap(identity());
  }

  private static Optional<ProviderMinimum> minimumOf(ResultSet rs, int rowNum) throws SQLException {
    var amount = rs.getBigDecimal("minimum_volume");
    var currency = rs.getString("minimum_volume_currency");
    return amount == null
        ? Optional.empty()
        : Optional.of(new ProviderMinimum(amount, requireNonNull(currency)));
  }
}
