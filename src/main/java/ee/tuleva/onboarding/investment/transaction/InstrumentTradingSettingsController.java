package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.admin.StatedOperator;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/investment-parameters/instrument-trading-settings")
@RequiredArgsConstructor
public class InstrumentTradingSettingsController {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");

  private final AdminTokenAuthenticator authenticator;
  private final InstrumentTradingSettings settings;
  private final Clock clock;

  @GetMapping
  public List<InstrumentTradingSettingResponse> settings(
      @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
          @Nullable StatedOperator statedOperator,
      @RequestHeader(name = "X-Admin-Token", required = false) @Nullable String token,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
          @Nullable LocalDate date) {
    authenticator.resolveOperator(statedOperator, token);
    LocalDate asOf = date == null ? LocalDate.now(clock.withZone(TALLINN)) : date;
    return settings.ofEveryActiveInstrument(asOf).stream()
        .map(InstrumentTradingSettingResponse::of)
        .toList();
  }
}
