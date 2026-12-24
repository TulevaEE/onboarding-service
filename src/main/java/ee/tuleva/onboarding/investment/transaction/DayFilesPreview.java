package ee.tuleva.onboarding.investment.transaction;

import static java.util.Map.Entry.comparingByKey;

import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import ee.tuleva.onboarding.investment.transaction.export.FileStamp;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailDraft;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

public record DayFilesPreview(
    String fingerprint, List<PreviewedFile> files, List<OrderEmailDraft> emails) {

  public DayFilesPreview {
    files = List.copyOf(files);
    emails = List.copyOf(emails);
  }

  public record PreviewedFile(String type, String fileName, String mimeType, String content) {}

  static DayFilesPreview of(
      Map<ExportFile, byte[]> brokerFiles, Instant previewedAt, List<OrderEmailDraft> emails) {
    return new DayFilesPreview(
        DayFilesFingerprint.of(brokerFiles).value(),
        brokerFiles.entrySet().stream()
            .sorted(comparingByKey())
            .map(
                file ->
                    new PreviewedFile(
                        file.getKey().metadataKey(),
                        file.getKey().fileName(FileStamp.firstPackage(previewedAt)),
                        file.getKey().mimeType(),
                        Base64.getEncoder().encodeToString(file.getValue())))
            .toList(),
        emails);
  }
}
