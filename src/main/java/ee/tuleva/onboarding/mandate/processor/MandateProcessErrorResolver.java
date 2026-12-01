package ee.tuleva.onboarding.mandate.processor;

import static java.util.function.Predicate.not;

import ee.tuleva.onboarding.error.response.ErrorResponse;
import ee.tuleva.onboarding.error.response.ErrorsResponse;
import ee.tuleva.onboarding.locale.LocaleService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class MandateProcessErrorResolver {

  private static final String ESTONIAN = "et";

  private static final Map<Integer, EpisError> CURATED_ERRORS =
      Map.of(
          0,
          new EpisError(
              "mandate.processing.error.epis.technical.error", "Technical error from EPIS"),
          40551,
          new EpisError(
              "mandate.processing.error.epis.already.active.contributions.fund",
              "Already active contributions fund"),
          41255,
          new EpisError(
              "mandate.processing.error.epis.contributions.not.stopped.by.application",
              "Contributions were not stopped by an application"),
          41265,
          new EpisError(
              "mandate.processing.error.epis.receives.pension",
              "Pensionikeskus records the person as receiving a pension"));

  private static final String REFUSED_ERROR_CODE = "mandate.processing.error.epis.refused";

  private static final EpisError UNKNOWN_ERROR =
      new EpisError("mandate.processing.error.epis.unknown", "Unknown error from EPIS");

  private final LocaleService localeService;

  private record EpisError(String code, String message) {}

  public ErrorsResponse getErrors(List<MandateProcess> processes) {
    if (processes.isEmpty()) {
      return ErrorsResponse.ofSingleError(
          "mandate.processing.error.not.sent", "Mandate was not sent to EPIS");
    }

    return new ErrorsResponse(
        processes.stream()
            .filter(process -> !process.isSuccessful().orElse(true))
            .map(this::resolveErrorResponseFromProcess)
            .toList());
  }

  private ErrorResponse resolveErrorResponseFromProcess(MandateProcess process) {
    EpisError error =
        curatedError(process)
            .or(() -> refusalWithEpisReason(process))
            .orElseGet(() -> unknownError(process));
    return ErrorResponse.builder()
        .arguments(List.of(process.getType().toString()))
        .code(error.code())
        .message(error.message())
        .build();
  }

  private Optional<EpisError> curatedError(MandateProcess process) {
    return process.getErrorCode().map(CURATED_ERRORS::get);
  }

  private Optional<EpisError> refusalWithEpisReason(MandateProcess process) {
    return episReasonInCurrentLanguage(process)
        .map(reason -> new EpisError(REFUSED_ERROR_CODE, reason));
  }

  private Optional<String> episReasonInCurrentLanguage(MandateProcess process) {
    Optional<String> estonian = present(process.getErrorMessageEst());
    Optional<String> english = present(process.getErrorMessage());
    return ESTONIAN.equals(localeService.getCurrentLanguage())
        ? estonian.or(() -> english)
        : english.or(() -> estonian);
  }

  private static Optional<String> present(@Nullable String text) {
    return Optional.ofNullable(text).filter(not(String::isBlank));
  }

  private EpisError unknownError(MandateProcess process) {
    log.warn(
        "Couldn't resolve EPIS error: processId={}, errorCode={}",
        process.getProcessId(),
        process.getErrorCode().orElse(null));
    return UNKNOWN_ERROR;
  }
}
