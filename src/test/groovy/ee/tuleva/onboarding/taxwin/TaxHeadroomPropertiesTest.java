package ee.tuleva.onboarding.taxwin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class TaxHeadroomPropertiesTest {

  @Test
  void thePurposeDeclarationIsReadFromItsEnvironmentVariable() {
    var environment =
        new SystemEnvironmentPropertySource(
            "systemEnvironment",
            Map.of("TAX_HEADROOM_PURPOSE_DECLARATION_ID", "isiku_maksuandmed"));

    var properties =
        new Binder(ConfigurationPropertySources.from(environment))
            .bind("tax-headroom", TaxHeadroomProperties.class)
            .get();

    assertThat(properties.purposeDeclarationId()).isEqualTo("isiku_maksuandmed");
  }
}
