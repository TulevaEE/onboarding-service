package ee.tuleva.onboarding.mandate.processor

import ee.tuleva.onboarding.error.response.ErrorResponse
import ee.tuleva.onboarding.error.response.ErrorsResponse
import ee.tuleva.onboarding.locale.LocaleService
import spock.lang.Specification
import spock.lang.Unroll

import static ee.tuleva.onboarding.applicationtype.ApplicationType.REJOIN
import static ee.tuleva.onboarding.applicationtype.ApplicationType.SELECTION
import static ee.tuleva.onboarding.applicationtype.ApplicationType.TRANSFER

class MandateProcessErrorResolverSpec extends Specification {

    static final int NO_PENSION_ACCOUNT = 40635
    static final String REASON_ENG = "The person has no pension account."
    static final String REASON_EST = "Isikul puudub pensionikonto."

    LocaleService localeService = Stub(LocaleService)

    MandateProcessErrorResolver service = new MandateProcessErrorResolver(localeService)

    def "getErrors: get errors response, dropping successful and unreported-status processes"() {
        when:
        ErrorsResponse errors = service.getErrors(sampleProcesses)
        then:
        errors.errors.size() == 5
        errors.errors.get(0).arguments.get(0) == sampleProcesses.get(0).type.toString()
        errors.errors.get(0).arguments.get(0) == sampleProcesses.get(0).type.toString()

        errors.errors.get(0).getCode() == "mandate.processing.error.epis.technical.error"
        errors.errors.get(1).getCode() == "mandate.processing.error.epis.already.active.contributions.fund"
        errors.errors.get(2).getCode() == "mandate.processing.error.epis.unknown"
        errors.errors.get(3).getCode() == "mandate.processing.error.epis.unknown"
        errors.errors.get(4).getCode() == "mandate.processing.error.epis.contributions.not.stopped.by.application"

        errors.errors.get(0).getMessage() == "Technical error from EPIS"
        errors.errors.get(1).getMessage() == "Already active contributions fund"
        errors.errors.get(2).getMessage() == "Unknown error from EPIS"
        errors.errors.get(3).getMessage() == "Unknown error from EPIS"
        errors.errors.get(4).getMessage() == "Contributions were not stopped by an application"

    }

    def "getErrors: a signed mandate with no process on record was never sent to EPIS"() {
        when:
        ErrorsResponse errors = service.getErrors([])
        then:
        errors == ErrorsResponse.ofSingleError("mandate.processing.error.not.sent", "Mandate was not sent to EPIS")
    }

    @Unroll
    def "getErrors: a refusal outside the curated codes shows the EPIS reason in #language when the texts are #errorMessage and #errorMessageEst"() {
        given:
        localeService.getCurrentLanguage() >> language
        def process = failedRejoin(errorCode, errorMessage, errorMessageEst)
        when:
        ErrorsResponse errors = service.getErrors([process])
        then:
        errors == ErrorsResponse.ofSingleError(ErrorResponse.builder()
            .code("mandate.processing.error.epis.refused")
            .message(expectedMessage)
            .arguments(["REJOIN"])
            .build())
        where:
        language | errorCode | errorMessage | errorMessageEst || expectedMessage
        "et"     | NO_PENSION_ACCOUNT | REASON_ENG   | REASON_EST      || REASON_EST
        "en"     | NO_PENSION_ACCOUNT | REASON_ENG   | REASON_EST      || REASON_ENG
        "ru"     | NO_PENSION_ACCOUNT | REASON_ENG   | REASON_EST      || REASON_ENG
        "et"     | NO_PENSION_ACCOUNT | REASON_ENG   | null            || REASON_ENG
        "et"     | NO_PENSION_ACCOUNT | REASON_ENG   | " "             || REASON_ENG
        "en"     | NO_PENSION_ACCOUNT | null         | REASON_EST      || REASON_EST
        "en"     | NO_PENSION_ACCOUNT | ""           | REASON_EST      || REASON_EST
        "et"     | null               | REASON_ENG   | REASON_EST      || REASON_EST
    }

    @Unroll
    def "getErrors: curated EPIS code #errorCode keeps its own error even when EPIS sends a reason"() {
        given:
        localeService.getCurrentLanguage() >> "et"
        def process = failedRejoin(errorCode, REASON_ENG, REASON_EST)
        when:
        ErrorsResponse errors = service.getErrors([process])
        then:
        errors == ErrorsResponse.ofSingleError(ErrorResponse.builder()
            .code(expectedCode)
            .message(expectedMessage)
            .arguments(["REJOIN"])
            .build())
        where:
        errorCode || expectedCode                                                             | expectedMessage
        0         || "mandate.processing.error.epis.technical.error"                          | "Technical error from EPIS"
        40551     || "mandate.processing.error.epis.already.active.contributions.fund"        | "Already active contributions fund"
        41255     || "mandate.processing.error.epis.contributions.not.stopped.by.application" | "Contributions were not stopped by an application"
        41265     || "mandate.processing.error.epis.receives.pension"                         | "Pensionikeskus records the person as receiving a pension"
    }

    @Unroll
    def "getErrors: a refusal with #errorMessage and #errorMessageEst as the EPIS reason is still an unknown EPIS error"() {
        given:
        localeService.getCurrentLanguage() >> "et"
        def process = failedRejoin(NO_PENSION_ACCOUNT, errorMessage, errorMessageEst)
        when:
        ErrorsResponse errors = service.getErrors([process])
        then:
        errors == ErrorsResponse.ofSingleError(ErrorResponse.builder()
            .code("mandate.processing.error.epis.unknown")
            .message("Unknown error from EPIS")
            .arguments(["REJOIN"])
            .build())
        where:
        errorMessage | errorMessageEst
        null         | null
        ""           | " "
    }

    private static MandateProcess failedRejoin(Integer errorCode, String errorMessage, String errorMessageEst) {
        MandateProcess.builder()
            .successful(false)
            .type(REJOIN)
            .errorCode(errorCode)
            .errorMessage(errorMessage)
            .errorMessageEst(errorMessageEst)
            .processId("123")
            .build()
    }

    List<MandateProcess> sampleProcesses = [
            MandateProcess.builder()
                    .successful(false)
                    .type(SELECTION)
                    .errorCode(0)
                    .processId("123")
                    .build()
            ,
            MandateProcess.builder()
                    .successful(false)
                    .type(TRANSFER)
                    .errorCode(40551)
                    .processId("123")
                    .build()
            ,
            MandateProcess.builder()
                    .successful(false)
                    .type(TRANSFER)
                    .errorCode(12345)
                    .processId("123")
                    .build()
            ,
            MandateProcess.builder()
                    .successful(false)
                    .type(TRANSFER)
                    .errorCode(null)
                    .processId("123")
                    .build()
            ,
            MandateProcess.builder()
                    .successful(false)
                    .type(TRANSFER)
                    .errorCode(41255)
                    .processId("123")
                    .build()
            ,
            MandateProcess.builder()
                    .successful(true)
                    .type(TRANSFER)
                    .errorCode(40551)
                    .processId("123")
                    .build()
            ,
            MandateProcess.builder()
                    .successful(null)
                    .type(TRANSFER)
                    .errorCode(40551)
                    .processId("123")
                    .build()

    ]
}
