package ee.tuleva.onboarding.config.openinview;

import org.jspecify.annotations.Nullable;

record OpenInViewReliance(
    OpenInViewRelianceKind kind,
    String entity,
    @Nullable String endpoint,
    @Nullable String location) {}
