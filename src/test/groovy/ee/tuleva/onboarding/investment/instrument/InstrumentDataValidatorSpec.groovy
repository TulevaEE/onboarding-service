package ee.tuleva.onboarding.investment.instrument

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueProvider
import ee.tuleva.onboarding.deadline.PublicHolidays
import ee.tuleva.onboarding.instrument.BenchmarkProxy
import ee.tuleva.onboarding.instrument.InstrumentReference
import ee.tuleva.onboarding.instrument.InstrumentReferenceService
import ee.tuleva.onboarding.instrument.InstrumentReferenceService.UnresolvableBenchmarkProxyException
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository
import ee.tuleva.onboarding.investment.portfolio.PositionLimit
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository
import ee.tuleva.onboarding.investment.portfolio.Provider
import ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings
import ee.tuleva.onboarding.investment.transaction.InstrumentType
import spock.lang.Specification

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75
import static ee.tuleva.onboarding.instrument.InstrumentReferenceFixture.anInstrument
import static ee.tuleva.onboarding.investment.instrument.InstrumentDataValidator.Severity.FAIL
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND
import static ee.tuleva.onboarding.investment.instrument.InstrumentDataValidator.Severity.WARNING

class InstrumentDataValidatorSpec extends Specification {

  InstrumentReferenceService instrumentReferenceService = Mock()
  ModelPortfolioAllocationRepository allocationRepository = Mock()
  PositionLimitRepository positionLimitRepository = Mock()
  Map<String, InstrumentType> instrumentTypes = [:]
  InstrumentTradingSettings tradingSettings = Stub() {
    knownTypeOf(_ as String) >> { String isin -> Optional.ofNullable(instrumentTypes[isin]) }
  }
  FundValueProvider fundValueProvider = Mock()
  PublicHolidays publicHolidays = Mock()
  Clock clock = Clock.fixed(Instant.parse("2026-05-28T10:00:00Z"), ZoneId.of("Europe/Tallinn"))

  InstrumentDataValidator validator = new InstrumentDataValidator(
      instrumentReferenceService, allocationRepository, tradingSettings, positionLimitRepository,
      fundValueProvider, publicHolidays, clock)

  def effectiveDate = LocalDate.of(2026, 5, 28)
  def isin1 = "IE00B4L5Y983"
  def isin2 = "IE00B4L5YC18"

  def "returns empty findings when no allocations"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> []

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.isEmpty()
  }

  def "FAIL when ISIN not in instrument_reference"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.empty()
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.any { it.severity() == FAIL && it.message().contains(isin1) && it.message().contains("not in instrument_reference") }
  }

  def "FAIL when weights do not sum to 1.0"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [
        allocation(isin1, 0.6), allocation(isin2, 0.3)
    ]
    instrumentReferenceService.findByIsin(_) >> Optional.of(instrument(active: true))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1), positionLimit(isin2)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.any { it.severity() == FAIL && it.message().contains("Weight sum") }
  }

  def "no weight finding when weights sum to 1.0"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [
        allocation(isin1, 0.6), allocation(isin2, 0.4)
    ]
    instrumentReferenceService.findByIsin(_) >> Optional.of(instrument(active: true))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1), positionLimit(isin2)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.every { !it.message().contains("Weight sum") }
  }

  def "FAIL when position limit missing for ISIN"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> []
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.any { it.severity() == FAIL && it.message().contains("No position limit") }
  }

  def "a TKF100 model portfolio is valid without an issuer-level limit row"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TKF100, effectiveDate) >> [allocation(isin1, 1.0, Provider.ISHARES)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true))
    positionLimitRepository.findLatestByFundAsOf(TKF100, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TKF100, effectiveDate)

    then:
    findings.isEmpty()
  }

  def "FAIL when the benchmark proxy configured for a category cannot be resolved"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true, benchmarkCategory: "EQUITY_DM", eodhdTicker: "EUNL.XETRA"))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy("EQUITY_DM", true) >> {
      throw new UnresolvableBenchmarkProxyException(
          "Benchmark proxy instrument is missing from the instrument reference cache: benchmarkCategory=EQUITY_DM, role=etfProxyIsin, proxyIsin=IE00B4L5Y983")
    }

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.any { it.severity() == FAIL && it.message().contains("No benchmark proxy") }
  }

  def "skips benchmark proxy check when category is null"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true, benchmarkCategory: null))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.every { !it.message().contains("No benchmark proxy") }
  }

  def "FAIL when instrument is inactive"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: false))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.any { it.severity() == FAIL && it.message().contains("active=false") }
  }

  def "a deactivated instrument reports only active=false, not the consequences of not fetching"() {
    given:
    def futureDate = LocalDate.of(2026, 6, 1)
    def alloc = ModelPortfolioAllocation.builder()
        .effectiveDate(futureDate).fund(TUK75).isin(isin1).weight(1.0).ticker("WRONG.DE").build()
    allocationRepository.findByFundAndEffectiveDate(TUK75, futureDate) >> [alloc]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(
        instrument(active: false, benchmarkCategory: "EQUITY_DM", eodhdTicker: "EUNL.XETRA", yahooTicker: "EUNL.DE"))
    positionLimitRepository.findLatestByFundAsOf(TUK75, futureDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.empty()
    publicHolidays.previousWorkingDay(_) >> { LocalDate d -> d.minusDays(1) }
    fundValueProvider.getValueForDate(_, _) >> Optional.empty()

    when:
    def findings = validator.validate(TUK75, futureDate)

    then:
    findings.collect { it.message() } == [
        "ISIN %s is active=false in instrument_reference — prices not being fetched".formatted(isin1)
    ]
  }

  def "a deactivated instrument is still found, never reported as missing from instrument_reference"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: false))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.every { !it.message().contains("not in instrument_reference") }
  }

  def "WARNING when ticker mismatch between allocation and instrument_reference"() {
    given:
    def alloc = ModelPortfolioAllocation.builder()
        .effectiveDate(effectiveDate).fund(TUK75).isin(isin1).weight(1.0).ticker("WRONG.DE").build()
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [alloc]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true, yahooTicker: "EUNL.DE"))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.any { it.severity() == WARNING && it.message().contains("Ticker mismatch") }
  }

  def "no ticker finding when tickers match"() {
    given:
    def alloc = ModelPortfolioAllocation.builder()
        .effectiveDate(effectiveDate).fund(TUK75).isin(isin1).weight(1.0).ticker("EUNL.DE").build()
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [alloc]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true, yahooTicker: "EUNL.DE"))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.every { !it.message().contains("Ticker mismatch") }
  }

  def "skips ticker check when allocation ticker is null"() {
    given:
    def alloc = ModelPortfolioAllocation.builder()
        .effectiveDate(effectiveDate).fund(TUK75).isin(isin1).weight(1.0).ticker(null).build()
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [alloc]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.every { !it.message().contains("Ticker mismatch") }
  }

  def "FAIL when future allocation has insufficient price history"() {
    given:
    def futureDate = LocalDate.of(2026, 6, 1)
    allocationRepository.findByFundAndEffectiveDate(TUK75, futureDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true, eodhdTicker: "EUNL.XETRA"))
    positionLimitRepository.findLatestByFundAsOf(TUK75, futureDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))
    publicHolidays.previousWorkingDay(_) >> { LocalDate d -> d.minusDays(1) }
    fundValueProvider.getValueForDate(_, _) >> Optional.empty()

    when:
    def findings = validator.validate(TUK75, futureDate)

    then:
    findings.any { it.severity() == FAIL && it.message().contains("business days of prices") }
  }

  def "FAIL when only a single stale price exists, not enough distinct days"() {
    given:
    def futureDate = LocalDate.of(2026, 6, 1)
    allocationRepository.findByFundAndEffectiveDate(TUK75, futureDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true, eodhdTicker: "EUNL.XETRA"))
    positionLimitRepository.findLatestByFundAsOf(TUK75, futureDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))
    publicHolidays.previousWorkingDay(_) >> { LocalDate d -> d.minusDays(1) }
    // a price exists on exactly one business day; every other day has none
    fundValueProvider.getValueForDate("EUNL.XETRA", LocalDate.of(2026, 5, 31)) >> Optional.of(Mock(FundValue))
    fundValueProvider.getValueForDate(_ as String, _ as LocalDate) >> Optional.empty()

    when:
    def findings = validator.validate(TUK75, futureDate)

    then:
    // must use exact-date lookup, never the on-or-before getLatestValue (which a single stale price would satisfy)
    0 * fundValueProvider.getLatestValue(_, _)
    findings.any { it.severity() == FAIL && it.message().contains("business days of prices") }
  }

  def "does not count EODHD prices for an instrument that is not listed on EODHD"() {
    given:
    def futureDate = LocalDate.of(2026, 6, 1)
    allocationRepository.findByFundAndEffectiveDate(TUK75, futureDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(
        instrument(active: true, isin: isin1, eodhdTicker: "EUNL.LSE", eodhdListed: false))
    positionLimitRepository.findLatestByFundAsOf(TUK75, futureDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))
    publicHolidays.previousWorkingDay(_) >> { LocalDate d -> d.minusDays(1) }

    when:
    def findings = validator.validate(TUK75, futureDate)

    then:
    0 * fundValueProvider.getValueForDate(_, _)
    findings.any { it.severity() == FAIL && it.message().contains("business days of prices") }
  }

  def "counts an EODHD price day for a Paris-listed ETF, which the NAV prices at when Euronext has no close"() {
    given:
    def futureDate = LocalDate.of(2026, 6, 1)
    allocationRepository.findByFundAndEffectiveDate(TUK75, futureDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(
        instrument(active: true, isin: isin1, eodhdTicker: "USAS.PA.EODHD"))
    positionLimitRepository.findLatestByFundAsOf(TUK75, futureDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))
    publicHolidays.previousWorkingDay(_) >> { LocalDate d -> d.minusDays(1) }
    fundValueProvider.getValueForDate("USAS.PA.EODHD", _ as LocalDate) >> Optional.of(Mock(FundValue))
    fundValueProvider.getValueForDate(_ as String, _ as LocalDate) >> Optional.empty()

    when:
    def findings = validator.validate(TUK75, futureDate)

    then:
    !findings.any { it.message().contains("business days of prices") }
  }

  def "no price history check when effective date is today or past"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    0 * fundValueProvider.getValueForDate(_, _)
    findings.every { !it.message().contains("business days of prices") }
  }

  def "no price history finding when sufficient prices exist"() {
    given:
    def futureDate = LocalDate.of(2026, 6, 1)
    allocationRepository.findByFundAndEffectiveDate(TUK75, futureDate) >> [allocation(isin1, 1.0)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(active: true, eodhdTicker: "EUNL.XETRA"))
    positionLimitRepository.findLatestByFundAsOf(TUK75, futureDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))
    publicHolidays.previousWorkingDay(_) >> { LocalDate d -> d.minusDays(1) }
    fundValueProvider.getValueForDate(_ as String, _ as LocalDate) >> Optional.of(Mock(FundValue))

    when:
    def findings = validator.validate(TUK75, futureDate)

    then:
    findings.every { !it.message().contains("business days of prices") }
  }

  def "all checks pass with valid data"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [
        allocation(isin1, 0.6), allocation(isin2, 0.4)
    ]
    instrumentReferenceService.findByIsin(_) >> Optional.of(instrument(active: true))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1), positionLimit(isin2)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.isEmpty()
  }

  def "FAIL when a fund allocation has no domicile, before a wrong settlement date is ever calculated"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [fundAllocation(isin1)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(isin: isin1, country: country))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.any { it.severity() == FAIL && it.message().contains(isin1) && it.message().contains("domicile") }

    where:
    country << [null, "", "GB"]
  }

  def "no domicile finding for a fund allocation whose country is a supported domicile"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [fundAllocation(isin1)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(isin: isin1, country: "lu"))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.every { !it.message().contains("domicile") }
  }

  def "no domicile finding for an ETF allocation, which settles on TARGET2 wherever it is domiciled"() {
    given:
    allocationRepository.findByFundAndEffectiveDate(TUK75, effectiveDate) >> [etfAllocation(isin1)]
    instrumentReferenceService.findByIsin(isin1) >> Optional.of(instrument(isin: isin1, country: null))
    positionLimitRepository.findLatestByFundAsOf(TUK75, effectiveDate) >> [positionLimit(isin1)]
    instrumentReferenceService.resolveBenchmarkProxy(_, _) >> Optional.of(new BenchmarkProxy(null, "MSCI_WORLD"))

    when:
    def findings = validator.validate(TUK75, effectiveDate)

    then:
    findings.every { !it.message().contains("domicile") }
  }

  private ModelPortfolioAllocation allocation(String isin, BigDecimal weight, Provider provider = null) {
    ModelPortfolioAllocation.builder()
        .effectiveDate(effectiveDate).fund(TUK75).isin(isin).weight(weight).provider(provider).build()
  }

  private ModelPortfolioAllocation fundAllocation(String isin) {
    instrumentTypes[isin] = FUND
    allocation(isin, 1.0)
  }

  private ModelPortfolioAllocation etfAllocation(String isin) {
    instrumentTypes[isin] = ETF
    allocation(isin, 1.0)
  }

  private PositionLimit positionLimit(String isin) {
    PositionLimit.builder()
        .effectiveDate(effectiveDate).fund(TUK75).isin(isin)
        .softLimitPercent(0.15).hardLimitPercent(0.20).build()
  }

  private InstrumentReference instrument(Map props = [:]) {
    def fixture = anInstrument()
        .active(props.containsKey("active") ? props.active : true)
        .eodhdListed(props.containsKey("eodhdListed") ? props.eodhdListed : true)
    if (props.containsKey("country")) fixture.country(props.country)
    if (props.benchmarkCategory) fixture.benchmarkCategory(props.benchmarkCategory)
    if (props.eodhdTicker) fixture.eodhdTicker(props.eodhdTicker)
    if (props.yahooTicker) fixture.yahooTicker(props.yahooTicker)
    if (props.isin) fixture.isin(props.isin)
    return fixture.build()
  }
}
