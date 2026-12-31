package ee.tuleva.onboarding.taxwin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.YearMonth;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

class TaxWinMockProfileTest {

  private static final String PERSONAL_CODE = "38888888888";

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withUserConfiguration(RemoteClients.class)
          .withBean(RestClient.Builder.class, RestClient::builder)
          .withPropertyValues(
              "spring.profiles.active=mock", "tax-headroom.x-road-url=http://xroad.test");

  @Test
  void theMockProfileApprovesASignedConsentAndServesDeclaredIncomeWithoutXRoad() {
    contextRunner.run(
        context -> {
          var consentClient = context.getBean(ConsentServiceClient.class);
          var incomeClient = context.getBean(TaxCertificateClient.class);
          var window = IncomeWindow.endingBefore(YearMonth.of(2026, 12));

          assertThat(consentClient.findReference(PERSONAL_CODE)).isEmpty();
          var document =
              (ConsentDocument) consentClient.requestConsent(PERSONAL_CODE, Locale.ENGLISH);
          consentClient.approve(document.confirmReference(), document.pdf());
          assertThat(consentClient.requestConsent(PERSONAL_CODE, Locale.ENGLISH))
              .isEqualTo(new ConsentAlreadyApproved());
          var reference = consentClient.findReference(PERSONAL_CODE).orElseThrow();
          assertThat(incomeClient.declaredIncome(PERSONAL_CODE, reference, window))
              .hasSize(12)
              .containsKeys(window.first(), window.last());
        });
  }

  @Configuration
  @ComponentScan({"ee.tuleva.onboarding.taxwin.consent", "ee.tuleva.onboarding.taxwin.income"})
  static class RemoteClients {}
}
