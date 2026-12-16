package ee.tuleva.onboarding.aml.sanctions;

public record AmlServiceVerdict(long screeningId, boolean sanctionHit, boolean pepHit) {}
