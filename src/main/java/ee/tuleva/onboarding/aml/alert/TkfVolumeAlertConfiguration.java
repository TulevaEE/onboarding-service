package ee.tuleva.onboarding.aml.alert;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(TkfVolumeAlertProperties.class)
class TkfVolumeAlertConfiguration {}
