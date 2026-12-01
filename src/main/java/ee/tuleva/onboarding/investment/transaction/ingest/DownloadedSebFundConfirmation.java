package ee.tuleva.onboarding.investment.transaction.ingest;

import java.time.Instant;

record DownloadedSebFundConfirmation(byte[] pdf, Instant uploadedAt) {}
