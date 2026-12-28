package ee.tuleva.onboarding.country

import spock.lang.Specification
import spock.lang.Unroll

class CountryCodesSpec extends Specification {

    @Unroll
    def "converts alpha-3 country code #input to alpha-2 #expected"() {
        expect:
        CountryCodes.toAlpha2(input) == expected
        where:
        input   | expected
        "EST"   | "EE"
        "DEU"   | "DE"
        "GBR"   | "GB"
        "est"   | "EE"
        null    | null
        ""      | null
        "   "   | null
        "XXX"   | "XXX"
        "EE"    | "EE"
    }

    @Unroll
    def "converts ISO 3166-1 numeric country code #input to alpha-2 #expected"() {
        expect:
        CountryCodes.numericToAlpha2(input) == expected
        where:
        input   | expected
        "233"   | "EE"
        "578"   | "NO"
        "643"   | "RU"
        "408"   | "KP"
        "826"   | "GB"
        "004"   | "AF"
        "4"     | "AF"
        "076"   | "BR"
        " 233 " | "EE"
        null    | null
        ""      | null
        "   "   | null
        "999"   | "999"
        "99999999999" | "99999999999"
        "EE"    | "EE"
    }

    @Unroll
    def "sanctions-critical numeric #input maps to exactly #expected"() {
        expect:
        CountryCodes.numericToAlpha2(input) == expected
        where:
        input | expected
        "643" | "RU"
        "408" | "KP"
        "364" | "IR"
        "760" | "SY"
        "112" | "BY"
        "192" | "CU"
        "104" | "MM"
        "004" | "AF"
        "862" | "VE"
        "156" | "CN"
        "784" | "AE"
        "729" | "SD"
        "728" | "SS"
        "233" | "EE"
        "352" | "IS"
        "438" | "LI"
        "578" | "NO"
    }

    @Unroll
    def "maps the neighbouring non-EEA country #input to #expected"() {
        expect:
        CountryCodes.numericToAlpha2(input) == expected
        where:
        input | expected
        "031" | "AZ"
        "051" | "AM"
        "268" | "GE"
        "398" | "KZ"
        "498" | "MD"
        "860" | "UZ"
    }

    def "every ISO 3166-1 country is mapped"() {
        expect:
        CountryCodes.mappedAlpha2Codes() == Locale.getISOCountries() as Set
    }

    @Unroll
    def "a country code #input is known as #expected"() {
        expect:
        CountryCodes.toKnownAlpha2(input) == expected
        where:
        input | expected
        "643" | "RU"
        "RUS" | "RU"
        "RU"  | "RU"
        "898" | null
        "XXX" | null
        "XX"  | null
        ""    | null
        null  | null
    }
}
