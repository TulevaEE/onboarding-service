package ee.tuleva.onboarding.investment.transaction;

import org.jspecify.annotations.NullMarked;

@NullMarked
record OrderEmailFile(String fileName, String mimeType, byte[] content) {}
