package ee.tuleva.onboarding.investment.transaction.portfolio

import ee.tuleva.onboarding.investment.transaction.TransactionType
import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisCalculator.ExecutionEvent
import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisCalculator.PriorPosition
import spock.lang.Specification
import spock.lang.Unroll

import java.math.BigDecimal
import java.time.LocalDate
import java.util.Optional

class CostBasisCalculatorSpec extends Specification {

    private static final String FUND_ISIN = "EE3600109435"
    private static final String INSTRUMENT_ISIN = "IE00BFNM3G45"
    private static final LocalDate DATE = LocalDate.of(2026, 5, 1)

    private CostBasisCalculator calculator = new CostBasisCalculator()

    @Unroll
    def "BUY: prior #priorQty costing #priorTotal + BUY #buyQty @ #buyPrice (commission #commission) => qty=#expectedQty avg=#expectedAvg total=#expectedTotal"() {
        given:
        def prior = Optional.of(new PriorPosition(new BigDecimal(priorQty), new BigDecimal(priorTotal)))
        def execs = [
                new ExecutionEvent(TransactionType.BUY, new BigDecimal(buyQty), new BigDecimal(buyPrice), new BigDecimal(commission))
        ]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.quantity.compareTo(new BigDecimal(expectedQty)) == 0
        result.avgUnitCost.compareTo(new BigDecimal(expectedAvg)) == 0
        result.totalCost.compareTo(new BigDecimal(expectedTotal)) == 0

        where:
        priorQty | priorTotal   | buyQty | buyPrice | commission || expectedQty | expectedAvg   | expectedTotal
        "100000" | "1000000.00" | "20000" | "11.00" | "50.00"    || "120000"    | "10.16666667" | "1220000.00"
        "0"      | "0"          | "1000"  | "5.00"  | "0"        || "1000"      | "5.00000000"  | "5000.00"
        "0"      | "0"          | "1000"  | "5.00"  | "10"       || "1000"      | "5.00000000"  | "5000.00"
    }

    def "buy_excludesBrokerCommissionFromTotalCostToMatchLegacyAppScript"() {
        given:
        def prior = Optional.of(new PriorPosition(new BigDecimal("0"), new BigDecimal("0")))
        def execs = [
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("1000"), new BigDecimal("10.00"), new BigDecimal("5.00"))
        ]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.totalCost.compareTo(new BigDecimal("10000.00")) == 0
        result.avgUnitCost.compareTo(new BigDecimal("10.00000000")) == 0
        result.quantity.compareTo(new BigDecimal("1000")) == 0
    }

    def "BUY accumulates same-day multiple executions"() {
        given:
        def prior = Optional.of(new PriorPosition(new BigDecimal("0"), new BigDecimal("0")))
        def execs = [
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("100"), new BigDecimal("10.00"), BigDecimal.ZERO),
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("200"), new BigDecimal("11.00"), BigDecimal.ZERO),
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("100"), new BigDecimal("12.00"), BigDecimal.ZERO)
        ]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.quantity.compareTo(new BigDecimal("400")) == 0
        result.totalCost.compareTo(new BigDecimal("4400.00")) == 0
        result.avgUnitCost.compareTo(new BigDecimal("11.00000000")) == 0
    }

    def "SELL: partial sell removes the cost of the units sold at the average cost"() {
        given:
        def prior = Optional.of(new PriorPosition(new BigDecimal("1000"), new BigDecimal("10000.00")))
        def execs = [
                new ExecutionEvent(TransactionType.SELL, new BigDecimal("400"), new BigDecimal("12.00"), BigDecimal.ZERO)
        ]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.quantity.compareTo(new BigDecimal("600")) == 0
        result.totalCost.compareTo(new BigDecimal("6000.00")) == 0
        result.avgUnitCost.compareTo(new BigDecimal("10.00000000")) == 0
    }

    def "SELL: full liquidation zeroes the row"() {
        given:
        def prior = Optional.of(new PriorPosition(new BigDecimal("1000"), new BigDecimal("10000.00")))
        def execs = [
                new ExecutionEvent(TransactionType.SELL, new BigDecimal("1000"), new BigDecimal("12.00"), BigDecimal.ZERO)
        ]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.quantity.compareTo(BigDecimal.ZERO) == 0
        result.totalCost.compareTo(BigDecimal.ZERO) == 0
        result.avgUnitCost.compareTo(BigDecimal.ZERO) == 0
        result.deltaQuantity.compareTo(new BigDecimal("-1000")) == 0
    }

    def "SELL: over-sell fails the control instead of clamping and names the units held and sold"() {
        given:
        def prior = Optional.of(new PriorPosition(new BigDecimal("100"), new BigDecimal("1000.00")))
        def execs = [
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("20"), new BigDecimal("11.00"), BigDecimal.ZERO),
                new ExecutionEvent(TransactionType.SELL, new BigDecimal("500"), new BigDecimal("12.00"), BigDecimal.ZERO)
        ]

        when:
        calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        def oversell = thrown(CostBasisOversellException)
        oversell.oversell == new CostBasisOversell(FUND_ISIN, INSTRUMENT_ISIN, DATE, new BigDecimal("120"), new BigDecimal("500"))
    }

    def "new ISIN: no prior, first BUY sets initial state"() {
        given:
        def execs = [
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("500"), new BigDecimal("7.50"), new BigDecimal("25"))
        ]

        when:
        def result = calculator.calculate(Optional.empty(), execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.quantity.compareTo(new BigDecimal("500")) == 0
        result.totalCost.compareTo(new BigDecimal("3750.00")) == 0
        result.avgUnitCost.compareTo(new BigDecimal("7.50000000")) == 0
        result.deltaQuantity.compareTo(new BigDecimal("500")) == 0
        result.source == "DERIVED"
    }

    def "no executions and no prior: returns zeroed position"() {
        when:
        def result = calculator.calculate(Optional.empty(), [], FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.quantity.compareTo(BigDecimal.ZERO) == 0
        result.totalCost.compareTo(BigDecimal.ZERO) == 0
        result.avgUnitCost.compareTo(BigDecimal.ZERO) == 0
    }

    def "carry-over: no executions but prior exists keeps prior values"() {
        given:
        def prior = Optional.of(new PriorPosition(new BigDecimal("100"), new BigDecimal("1000.00")))

        when:
        def result = calculator.calculate(prior, [], FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.quantity.compareTo(new BigDecimal("100")) == 0
        result.totalCost.compareTo(new BigDecimal("1000.00")) == 0
        result.avgUnitCost.compareTo(new BigDecimal("10.00000000")) == 0
        result.deltaQuantity.compareTo(BigDecimal.ZERO) == 0
    }

    def "commission excluded from cost basis for BUY"() {
        given:
        def prior = Optional.of(new PriorPosition(new BigDecimal("0"), new BigDecimal("0")))
        def execs = [
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("100"), new BigDecimal("10.00"), new BigDecimal("100"))
        ]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.totalCost.compareTo(new BigDecimal("1000.00")) == 0
        result.avgUnitCost.compareTo(new BigDecimal("10.00000000")) == 0
    }

    def "mixed BUY then SELL same day"() {
        given:
        def prior = Optional.of(new PriorPosition(new BigDecimal("0"), new BigDecimal("0")))
        def execs = [
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("1000"), new BigDecimal("10.00"), BigDecimal.ZERO),
                new ExecutionEvent(TransactionType.SELL, new BigDecimal("400"), new BigDecimal("12.00"), BigDecimal.ZERO)
        ]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.quantity.compareTo(new BigDecimal("600")) == 0
        result.totalCost.compareTo(new BigDecimal("6000.00")) == 0
        result.avgUnitCost.compareTo(new BigDecimal("10.00000000")) == 0
    }

    def "BUY with null unit price fails loudly instead of adding zero-cost units"() {
        given:
        def execs = [
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("1000"), null, BigDecimal.ZERO)
        ]

        when:
        calculator.calculate(Optional.empty(), execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        thrown(IllegalStateException)
    }

    def "BUY with non-positive unit price fails loudly"() {
        given:
        def execs = [
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("1000"), BigDecimal.ZERO, BigDecimal.ZERO)
        ]

        when:
        calculator.calculate(Optional.empty(), execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        thrown(IllegalStateException)
    }

    def "SELL with null quantity fails loudly instead of leaving holdings unchanged"() {
        given:
        def prior = Optional.of(new PriorPosition(new BigDecimal("1000"), new BigDecimal("10000.00")))
        def execs = [
                new ExecutionEvent(TransactionType.SELL, null, new BigDecimal("12.00"), BigDecimal.ZERO)
        ]

        when:
        calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        thrown(IllegalStateException)
    }

    def "null commission treated as zero"() {
        given:
        def prior = Optional.empty()
        def execs = [
                new ExecutionEvent(TransactionType.BUY, new BigDecimal("100"), new BigDecimal("10.00"), null)
        ]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result.totalCost.compareTo(new BigDecimal("1000.00")) == 0
    }

    def "carry-over: no executions keeps the prior total instead of rebuilding it from the rounded average"() {
        given:
        def prior = Optional.of(new PriorPosition(30000001.0000, 300000011.00))

        when:
        def result = calculator.calculate(prior, [], FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result == costBasis(30000001.0000, 10.00000003, 300000011.00, 0.0000)
    }

    def "BUY adds the bought cost to the prior total, not to quantity times the rounded average"() {
        given:
        def prior = Optional.of(new PriorPosition(30000001.0000, 300000011.00))
        def execs = [new ExecutionEvent(TransactionType.BUY, 1.0000, 12.00, 0.00)]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result == costBasis(30000002.0000, 10.00000010, 300000023.00, 1.0000)
    }

    def "SELL removes cost in proportion to the units sold, without the rounded average"() {
        given:
        def prior = Optional.of(new PriorPosition(30000001.0000, 300000011.00))
        def execs = [new ExecutionEvent(TransactionType.SELL, 10000000.0000, 12.00, 0.00)]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result == costBasis(20000001.0000, 10.00000003, 200000010.67, -10000000.0000)
    }

    def "SELL of every unit after a buy leaves no cost behind"() {
        given:
        def prior = Optional.of(new PriorPosition(3.0000, 10.00))
        def execs = [
                new ExecutionEvent(TransactionType.BUY, 1.0000, 3.17, 0.00),
                new ExecutionEvent(TransactionType.SELL, 1.0000, 4.00, 0.00),
                new ExecutionEvent(TransactionType.SELL, 3.0000, 4.00, 0.00)
        ]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result == costBasis(0.0000, 0.00000000, 0.00, -3.0000)
    }

    def "a sold-out prior row starts the next purchase at zero cost, even with cost left on it by older code"() {
        given:
        def prior = Optional.of(new PriorPosition(0.0000, 0.10))
        def execs = [new ExecutionEvent(TransactionType.BUY, 1.0000, 12.00, 0.00)]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result == costBasis(1.0000, 12.00000000, 12.00, 1.0000)
    }

    def "a negative prior total cost is clamped to zero so the fund's other instruments keep advancing"() {
        given:
        def prior = Optional.of(new PriorPosition(100.0000, -1000.00))

        when:
        def result = calculator.calculate(prior, [], FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result == costBasis(100.0000, 0.00000000, 0.00, 0.0000)
    }

    def "a sold-out prior row with a negative leftover total also starts the next purchase at zero cost"() {
        given:
        def prior = Optional.of(new PriorPosition(0.0000, -0.01))
        def execs = [new ExecutionEvent(TransactionType.BUY, 1.0000, 12.00, 0.00)]

        when:
        def result = calculator.calculate(prior, execs, FUND_ISIN, INSTRUMENT_ISIN, DATE)

        then:
        result == costBasis(1.0000, 12.00000000, 12.00, 1.0000)
    }

    def "a baseline entry starts from its quantity times its average cost"() {
        given:
        def entry = PortfolioBaselineEntry.builder()
                .instrumentIsin(INSTRUMENT_ISIN)
                .quantity(67983559.1234)
                .avgUnitCost(5.00000123)
                .build()

        expect:
        PriorPosition.from(entry) == new PriorPosition(67983559.1234, 339917879.236777721782)
    }

    def "a stored cost-basis row carries its total cost forward"() {
        given:
        def row = costBasis(30000001.0000, 10.00000003, 300000011.00, 0.0000)

        expect:
        PriorPosition.from(row) == new PriorPosition(30000001.0000, 300000011.00)
    }

    private static PortfolioCostBasis costBasis(
            BigDecimal quantity, BigDecimal avgUnitCost, BigDecimal totalCost, BigDecimal deltaQuantity) {
        PortfolioCostBasis.builder()
                .fundIsin(FUND_ISIN)
                .instrumentIsin(INSTRUMENT_ISIN)
                .asOfDate(DATE)
                .quantity(quantity)
                .avgUnitCost(avgUnitCost)
                .totalCost(totalCost)
                .deltaQuantity(deltaQuantity)
                .source("DERIVED")
                .build()
    }
}
