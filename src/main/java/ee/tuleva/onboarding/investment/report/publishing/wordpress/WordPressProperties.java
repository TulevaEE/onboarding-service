package ee.tuleva.onboarding.investment.report.publishing.wordpress;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "investment-report-publishing.wordpress")
record WordPressProperties(@Nullable String apiBase) {}
