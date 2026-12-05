package ee.tuleva.onboarding.investment.officialvalues;

import static org.springframework.http.HttpStatus.UNAUTHORIZED;

import ee.tuleva.onboarding.admin.StatedMachine;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/admin/official-values")
@RequiredArgsConstructor
public class OfficialValuesCheckController {

  private final OfficialValuesCheckService service;

  @PostMapping("/check")
  public OfficialValuesCheckResponse check(
      @RequestAttribute(name = StatedMachine.ATTRIBUTE, required = false)
          @Nullable StatedMachine machine,
      @Valid @RequestBody OfficialValuesCheckRequest request) {
    if (machine == null) {
      throw new ResponseStatusException(UNAUTHORIZED, "Machine statement missing");
    }
    return service.check(request, machine);
  }
}
