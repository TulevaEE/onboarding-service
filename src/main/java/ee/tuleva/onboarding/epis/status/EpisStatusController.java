package ee.tuleva.onboarding.epis.status;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class EpisStatusController {

  private final EpisCallMonitor episCallMonitor;

  @GetMapping("/v1/status")
  public ServiceStatus status() {
    return new ServiceStatus(episCallMonitor.status());
  }

  public record ServiceStatus(EpisStatus epis) {}
}
