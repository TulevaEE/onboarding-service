package ee.tuleva.onboarding.aml.risklevel;

import static java.util.function.Predicate.not;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import ee.tuleva.onboarding.aml.RedemptionRelease;
import ee.tuleva.onboarding.aml.RedemptionReleases;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@RequiredArgsConstructor
class AmlServiceRedemptionReleases implements RedemptionReleases {

  private static final ParameterizedTypeReference<List<@Nullable JsonNode>> RELEASES =
      new ParameterizedTypeReference<>() {};

  private final RestClient amlServiceRestClient;
  private final RetryTemplate amlServiceRetryTemplate;
  private final AmlServiceProperties properties;

  @Override
  public List<RedemptionRelease> pending() {
    String apiToken =
        properties
            .configuredApiToken()
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "aml-service API token is not configured, sending no request for the"
                            + " redemption releases"));
    List<@Nullable JsonNode> answer = amlServiceRetryTemplate.invoke(() -> fetch(apiToken));
    if (answer == null) {
      throw new IllegalStateException("aml-service answered without redemption releases");
    }
    List<RedemptionRelease> usable =
        answer.stream()
            .flatMap(item -> read(item).flatMap(AmlServiceRedemptionReleases::usable).stream())
            .toList();
    if (usable.size() < answer.size()) {
      log.error(
          "aml-service answered malformed redemption releases or ones without a release id,"
              + " request id, heldAt, reasons, by or reason, leaving them out: unusable={}, usable={}",
          answer.size() - usable.size(),
          usable.size());
    }
    return usable;
  }

  private @Nullable List<@Nullable JsonNode> fetch(String apiToken) {
    return amlServiceRestClient
        .get()
        .uri("/v1/redemption-releases")
        .accept(APPLICATION_JSON)
        .headers(headers -> headers.setBearerAuth(apiToken))
        .retrieve()
        .body(RELEASES);
  }

  private static Optional<Release> read(@Nullable JsonNode item) {
    try {
      return Optional.ofNullable(item)
          .filter(node -> node.has("heldAt"))
          .map(node -> JsonMapper.shared().treeToValue(node, Release.class));
    } catch (JacksonException e) {
      return Optional.empty();
    }
  }

  private static Optional<RedemptionRelease> usable(Release release) {
    Long releaseId = release.releaseId();
    UUID id = release.id();
    Optional<String> by = nonBlank(release.by());
    Optional<String> reason = nonBlank(release.reason());
    if (releaseId == null
        || id == null
        || !hasReasons(release.reasons())
        || by.isEmpty()
        || reason.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        new RedemptionRelease(
            releaseId,
            id,
            release.heldAt(),
            Set.copyOf(release.reasons()),
            by.get(),
            reason.get()));
  }

  private static boolean hasReasons(@Nullable List<@Nullable String> reasons) {
    return reasons != null
        && !reasons.isEmpty()
        && reasons.stream().allMatch(name -> nonBlank(name).isPresent());
  }

  private static Optional<String> nonBlank(@Nullable String text) {
    return Optional.ofNullable(text).filter(not(String::isBlank));
  }

  @JsonIgnoreProperties(ignoreUnknown = true)
  record Release(
      @Nullable Long releaseId,
      @Nullable UUID id,
      @Nullable Instant heldAt,
      @Nullable List<@Nullable String> reasons,
      @Nullable String by,
      @Nullable String reason) {}
}
