package ee.tuleva.onboarding.investment.transaction.ingest;

import static java.util.Objects.requireNonNull;

import org.jspecify.annotations.Nullable;

record OrderEmailCopyAttachment(String name, String sha256, @Nullable Integer orderRows) {

  OrderEmailCopyAttachment {
    requireNonNull(name, "name");
    requireNonNull(sha256, "sha256");
  }
}
