package ee.tuleva.onboarding.investment.fees.instrument

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue
import ee.tuleva.onboarding.comparisons.fundvalue.PriorityPriceProvider
import ee.tuleva.onboarding.comparisons.fundvalue.SourcedPrice
import ee.tuleva.onboarding.instrument.InstrumentReference
import ee.tuleva.onboarding.instrument.InstrumentReferenceService
import ee.tuleva.onboarding.investment.officialnav.OfficialNav
import ee.tuleva.onboarding.investment.officialnav.OfficialNavs
import spock.lang.Specification

import java.time.Instant
import java.time.LocalDate

import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.BLACKROCK
import static ee.tuleva.onboarding.instrument.OfficialNavSource.DWS
import static ee.tuleva.onboarding.investment.officialnav.UsdPerEurRate.ECB_REFERENCE
import static ee.tuleva.onboarding.investment.officialnav.UsdPerEurRate.LONDON_1600

class DayPriceReaderSpec extends Specification {

  static final String ISIN = "ZZ0000000001"
  static final LocalDate SUNDAY = LocalDate.of(2026, 11, 22)
  static final LocalDate FRIDAY = LocalDate.of(2026, 11, 20)
  static final LocalDate THURSDAY = LocalDate.of(2026, 11, 19)

  def priorityPriceProvider = Mock(PriorityPriceProvider)
  def instrumentReferenceService = Mock(InstrumentReferenceService)
  def officialNavs = Mock(OfficialNavs)
  def reader = new DayPriceReader(priorityPriceProvider, instrumentReferenceService, officialNavs)

  def "a mutual fund takes its own price for the day without the NAV cutoff"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument(null))
    priorityPriceProvider.resolve(ISIN, SUNDAY) >> Optional.of(feedPrice(FRIDAY))

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(navPrice()), LONDON_1600) ==
        Optional.of(new InstrumentPrice(12.34, FRIDAY, "BLACKROCK"))
  }

  def "a mutual fund whose own price is over a week old takes the NAV report's price"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument(null))
    priorityPriceProvider.resolve(ISIN, SUNDAY) >> Optional.of(feedPrice(SUNDAY.minusDays(8)))

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(navPrice()), LONDON_1600) == Optional.of(navPrice())
  }

  def "an exchange traded fund takes its issuer's official NAV in euros for the date the NAV priced it at"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument("ZZ01.XETRA"))
    officialNavs.hasPublishedOnOrAfter(ISIN, FRIDAY) >> true
    officialNavs.latestInEurOnOrBefore(ISIN, FRIDAY, LONDON_1600) >> Optional.of(officialNavInEur(FRIDAY))

    when:
    def price = reader.priceOn(ISIN, SUNDAY, holding(navPrice()), LONDON_1600)

    then:
    price == Optional.of(new InstrumentPrice(11.87654321, FRIDAY, "OFFICIAL_NAV"))
    0 * priorityPriceProvider.resolve(_, _)
  }

  def "an exchange traded fund takes its official NAV converted at the dollar rate it is asked for"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument("ZZ01.XETRA"))
    officialNavs.hasPublishedOnOrAfter(ISIN, FRIDAY) >> true
    officialNavs.latestInEurOnOrBefore(ISIN, FRIDAY, ECB_REFERENCE) >> Optional.of(officialNavInEur(FRIDAY))
    officialNavs.latestInEurOnOrBefore(ISIN, FRIDAY, LONDON_1600) >> Optional.empty()

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(navPrice()), ECB_REFERENCE) ==
        Optional.of(new InstrumentPrice(11.87654321, FRIDAY, "OFFICIAL_NAV"))
  }

  def "an exchange traded fund missing from the NAV report takes its official NAV converted at the dollar rate it is asked for"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument("ZZ01.XETRA"))
    officialNavs.latestInEurOnOrBefore(ISIN, SUNDAY, ECB_REFERENCE) >> Optional.of(officialNavInEur(FRIDAY))
    officialNavs.latestInEurOnOrBefore(ISIN, SUNDAY, LONDON_1600) >> Optional.empty()

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(null), ECB_REFERENCE) ==
        Optional.of(new InstrumentPrice(11.87654321, FRIDAY, "OFFICIAL_NAV"))
  }

  def "an exchange traded fund whose issuer has not published that date yet takes the close the NAV used, the same date"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument("ZZ01.XETRA"))
    officialNavs.hasPublishedOnOrAfter(ISIN, FRIDAY) >> false
    officialNavs.latestInEurOnOrBefore(ISIN, _, LONDON_1600) >> Optional.of(officialNavInEur(THURSDAY))

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(navPrice()), LONDON_1600) == Optional.of(navPrice())
  }

  def "on the issuer's non-dealing day an exchange traded fund takes the issuer's previous NAV"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument("ZZ01.XETRA"))
    officialNavs.hasPublishedOnOrAfter(ISIN, FRIDAY) >> true
    officialNavs.latestInEurOnOrBefore(ISIN, FRIDAY, LONDON_1600) >> Optional.of(officialNavInEur(THURSDAY))

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(navPrice()), LONDON_1600) ==
        Optional.of(new InstrumentPrice(11.87654321, THURSDAY, "OFFICIAL_NAV"))
  }

  def "an exchange traded fund whose official NAV has no euro value or is over a week old takes the close the NAV used"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument("ZZ01.XETRA"))
    officialNavs.hasPublishedOnOrAfter(ISIN, FRIDAY) >> true
    officialNavs.latestInEurOnOrBefore(ISIN, FRIDAY, LONDON_1600) >> officialNav

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(navPrice()), LONDON_1600) == Optional.of(navPrice())

    where:
    officialNav << [Optional.empty(), Optional.of(officialNavInEur(SUNDAY.minusDays(8)))]
  }

  def "an exchange traded fund missing from the NAV report takes its latest official NAV of the week"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument("ZZ01.XETRA"))
    officialNavs.latestInEurOnOrBefore(ISIN, SUNDAY, LONDON_1600) >> Optional.of(officialNavInEur(FRIDAY))

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(null), LONDON_1600) ==
        Optional.of(new InstrumentPrice(11.87654321, FRIDAY, "OFFICIAL_NAV"))
  }

  def "an exchange traded fund missing from the NAV report and without an official NAV takes its own price"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument("ZZ01.PA.EODHD"))
    officialNavs.latestInEurOnOrBefore(ISIN, SUNDAY, LONDON_1600) >> Optional.empty()
    priorityPriceProvider.resolve(ISIN, SUNDAY) >> Optional.of(feedPrice(FRIDAY))

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(null), LONDON_1600) ==
        Optional.of(new InstrumentPrice(12.34, FRIDAY, "BLACKROCK"))
  }

  def "an instrument missing from the reference is priced like a mutual fund"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.empty()
    priorityPriceProvider.resolve(ISIN, SUNDAY) >> Optional.of(feedPrice(FRIDAY))

    when:
    def price = reader.priceOn(ISIN, SUNDAY, holding(navPrice()), LONDON_1600)

    then:
    price == Optional.of(new InstrumentPrice(12.34, FRIDAY, "BLACKROCK"))
    0 * officialNavs._
  }

  def "a mutual fund without its own price and with a NAV report price over a week old has none"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument(null))
    priorityPriceProvider.resolve(ISIN, SUNDAY) >> Optional.empty()

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(navPriceOn(SUNDAY.minusDays(8))), LONDON_1600) == Optional.empty()
  }

  def "an exchange traded fund whose NAV used a close over a week old takes its latest official NAV of the week"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument("ZZ01.XETRA"))
    officialNavs.latestInEurOnOrBefore(ISIN, SUNDAY, LONDON_1600) >> Optional.of(officialNavInEur(FRIDAY))

    when:
    def price = reader.priceOn(ISIN, SUNDAY, holding(navPriceOn(SUNDAY.minusDays(8))), LONDON_1600)

    then:
    price == Optional.of(new InstrumentPrice(11.87654321, FRIDAY, "OFFICIAL_NAV"))
    0 * officialNavs.hasPublishedOnOrAfter(_, _)
  }

  def "without either price there is none"() {
    given:
    instrumentReferenceService.findByIsin(ISIN) >> Optional.of(instrument(null))
    priorityPriceProvider.resolve(ISIN, SUNDAY) >> Optional.empty()

    expect:
    reader.priceOn(ISIN, SUNDAY, holding(null), LONDON_1600) == Optional.empty()
  }

  private static InstrumentPrice navPrice() {
    navPriceOn(FRIDAY)
  }

  private static InstrumentPrice navPriceOn(LocalDate priceDate) {
    new InstrumentPrice(12.00, priceDate, "NAV_REPORT")
  }

  private static Holding holding(InstrumentPrice navPrice) {
    new Holding(1000.000, FRIDAY, UnitsSource.NAV_REPORT, navPrice)
  }

  private static OfficialNav officialNavInEur(LocalDate navDate) {
    new OfficialNav(ISIN, navDate, 11.87654321, "EUR", DWS, Instant.parse("2026-11-21T18:00:00Z"))
  }

  private static SourcedPrice feedPrice(LocalDate date) {
    new SourcedPrice(BLACKROCK, new FundValue("${ISIN}.BLACKROCK", date, 12.34, "BLACKROCK", Instant.parse("2026-11-21T08:00:00Z")))
  }

  private static InstrumentReference instrument(String eodhdTicker) {
    def instrument = new InstrumentReference()
    def field = InstrumentReference.getDeclaredField("eodhdTicker")
    field.setAccessible(true)
    field.set(instrument, eodhdTicker)
    instrument
  }
}
