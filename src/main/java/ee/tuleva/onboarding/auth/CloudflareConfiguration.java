package ee.tuleva.onboarding.auth;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(CloudflareProperties.class)
public class CloudflareConfiguration {}
