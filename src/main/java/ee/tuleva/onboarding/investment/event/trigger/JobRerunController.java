package ee.tuleva.onboarding.investment.event.trigger;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.investment.event.JobBusyException;
import ee.tuleva.onboarding.investment.transaction.AdminTokenAuthenticator;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/admin/investment-jobs")
@RequiredArgsConstructor
public class JobRerunController {

  private final AdminTokenAuthenticator authenticator;
  private final JobReruns jobReruns;

  @PostMapping("/{jobName}/runs")
  public ResponseEntity<JobRerunResponse> rerun(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @RequestHeader(name = "X-Admin-Token", required = false) @Nullable String token,
      @PathVariable String jobName,
      @Valid @RequestBody JobRerunRequest request) {
    var requester = requesterOf(statedOperator, token);
    var job =
        RerunnableJobs.named(jobName)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        NOT_FOUND, "Job cannot be rerun from here: jobName=" + jobName));
    try {
      return ResponseEntity.accepted().body(jobReruns.start(job, request.reason(), requester));
    } catch (JobBusyException e) {
      throw new ResponseStatusException(CONFLICT, e.getMessage(), e);
    }
  }

  private JobRerunRequester requesterOf(
      @Nullable StatedOperator statedOperator, @Nullable String token) {
    if (statedOperator != null) {
      return JobRerunRequester.stated(statedOperator);
    }
    if (token == null) {
      throw new ResponseStatusException(UNAUTHORIZED, "Admin token or operator statement missing");
    }
    return JobRerunRequester.tokenHolder(authenticator.resolveActor(token));
  }
}
