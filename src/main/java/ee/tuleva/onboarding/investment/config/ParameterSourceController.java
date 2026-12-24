package ee.tuleva.onboarding.investment.config;

import static ee.tuleva.onboarding.investment.config.ParameterChangeController.required;
import static org.springframework.http.HttpStatus.CREATED;

import ee.tuleva.onboarding.admin.StatedOperator;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class ParameterSourceController {

  private final ParameterSources sources;

  @PostMapping("/admin/investment-parameters/sources")
  @ResponseStatus(CREATED)
  public ParameterSourceResponse source(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @Valid @RequestBody ParameterSourceRequest request) {
    return sources.set(request, required(statedOperator));
  }
}
