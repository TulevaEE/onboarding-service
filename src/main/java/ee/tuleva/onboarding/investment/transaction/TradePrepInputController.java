package ee.tuleva.onboarding.investment.transaction;

import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/trade-prep")
@RequiredArgsConstructor
@Profile("!staging")
@NullMarked
public class TradePrepInputController {

  private final AdminTokenAuthenticator authenticator;
  private final TradePrepInputs tradePrepInputs;

  @GetMapping("/inputs")
  public List<TradePrepInput> inputs(
      @RequestHeader("X-Admin-Token") String token, @RequestParam("date") LocalDate date) {
    authenticator.resolveActor(token);

    return tradePrepInputs.on(date);
  }
}
