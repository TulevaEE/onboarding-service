package ee.tuleva.onboarding.investment.check.health

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.jdbc.core.simple.JdbcClient
import spock.lang.Specification

import java.time.LocalDate

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100

@DataJpaTest
class UnitReconciliationThresholdRepositorySpec extends Specification {

    private static final LocalDate NAV_DATE = LocalDate.parse("2026-12-04")

    @Autowired
    private UnitReconciliationThresholdRepository repository

    @Autowired
    private JdbcClient jdbcClient

    def "seeds a version in force for all NAV-calculated funds"() {
        expect:
        repository.inForceOn(TKF100, NAV_DATE).isPresent()
        repository.inForceOn(TUK75, NAV_DATE).isPresent()
        repository.inForceOn(TUK00, NAV_DATE).isPresent()
        repository.inForceOn(TUV100, NAV_DATE).isPresent()
    }

    def "the seeded versions are in force on every past NAV date"() {
        expect:
        repository.inForceOn(TKF100, LocalDate.parse("2020-01-02")).isPresent()
    }

    def "TKF100 has both warning and fail thresholds configured"() {
        when:
        def threshold = repository.inForceOn(TKF100, NAV_DATE).get()

        then:
        threshold.warningUnits == 0.5
        threshold.failUnits == 0.5
    }

    def "pillar 2/3 funds default to notify-only (no fail threshold)"() {
        expect:
        with(repository.inForceOn(fund, NAV_DATE).get()) {
            warningUnits == 0.5
            failUnits == null
        }

        where:
        fund << [TUK75, TUK00, TUV100]
    }

    def "a later version applies from its effective date and the earlier one before it"() {
        given:
        insertVersion(TUK75, "2026-12-10", 2.0)

        expect:
        repository.inForceOn(TUK75, LocalDate.parse("2026-12-09")).get().warningUnits == 0.5
        repository.inForceOn(TUK75, LocalDate.parse("2026-12-10")).get().warningUnits == 2.0
        repository.inForceOn(TUK75, LocalDate.parse("2026-12-11")).get().warningUnits == 2.0
    }

    def "of two versions on one effective date the later one applies"() {
        given:
        insertVersion(TUK00, "2026-12-10", 2.0)
        insertVersion(TUK00, "2026-12-10", 3.0)

        expect:
        repository.inForceOn(TUK00, LocalDate.parse("2026-12-10")).get().warningUnits == 3.0
    }

    def "a fund with no version on or before the date has no threshold"() {
        given:
        jdbcClient.sql("DELETE FROM investment_unit_reconciliation_threshold WHERE fund_code = 'TUV100'").update()
        insertVersion(TUV100, "2026-12-10", 2.0)

        expect:
        repository.inForceOn(TUV100, LocalDate.parse("2026-12-09")).isEmpty()
    }

    private void insertVersion(fund, String effectiveDate, BigDecimal warningUnits) {
        jdbcClient.sql("""
            INSERT INTO investment_unit_reconciliation_threshold (fund_code, effective_date, warning_units)
            VALUES (:fund, :effectiveDate, :warningUnits)
            """)
            .param("fund", fund.name())
            .param("effectiveDate", LocalDate.parse(effectiveDate))
            .param("warningUnits", warningUnits)
            .update()
    }
}
