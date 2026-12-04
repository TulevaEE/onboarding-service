package ee.tuleva.onboarding.investment.report.publishing;

import ee.tuleva.onboarding.investment.report.publishing.data.InvestmentReportDataService;
import ee.tuleva.onboarding.investment.report.publishing.pdf.InvestmentReportContext;
import ee.tuleva.onboarding.investment.report.publishing.pdf.InvestmentReportPdfGenerator;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.PageUpdateFailed.LeftUnchanged;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.PageUpdateFailed.LinkUnknown;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.PageUpdateFailed.NotLinked;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.PageUpdateFailed.Refused;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.WordPressMediaClient;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.WordPressMediaClient.UploadResult;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@ConditionalOnProperty(name = "investment-report-publishing.enabled", havingValue = "true")
@EnableConfigurationProperties(InvestmentReportPublishingProperties.class)
@RequiredArgsConstructor
public class InvestmentReportPublisher {

  private static final int MIN_END_OF_MONTH_DAY = 25;
  private static final BigDecimal ALLOCATION_LOWER = new BigDecimal("0.985");
  private static final BigDecimal ALLOCATION_UPPER = new BigDecimal("1.015");
  private static final String LOST_THE_LOCK_BEFORE_THE_REPOINT =
      "The publish lost its lock, so this fund page was not repointed: fund=%s";
  private static final String LOST_THE_LOCK_BEFORE_THE_EMAIL =
      "The publish lost its lock after repointing the fund pages, so the reports were not"
          + " e-mailed: month=%s";
  private static final String UPDATE_NOT_LINKED =
      "WordPress page update failed, so this run did not link the uploaded report; link it only"
          + " if the fund page links no newer report, or delete it from the media library after"
          + " checking that no fund page links it: fund=%s, file=%s, cause=%s";
  private static final String UPDATE_OUTCOME_UNKNOWN =
      "WordPress page update did not finish in a way the page shows, so whether it links the"
          + " uploaded report is unknown; check the fund page before deleting anything:"
          + " fund=%s, file=%s, cause=%s";
  private static final String UPLOAD_NOT_LINKED =
      "This run did not link the uploaded report; link it only if the fund page links no newer"
          + " report, or delete it from the media library after checking that no fund page links"
          + " it: fund=%s, file=%s";
  private static final String KEPT_THE_REPORT_THE_PAGE_LINKS =
      "This run did not link the uploaded report, so as not to replace a report that may be"
          + " newer; keep the report the fund page links, and delete the upload from the media"
          + " library only after checking that no fund page links it: fund=%s, file=%s";

  private final InvestmentReportDataService dataService;
  private final InvestmentReportPdfGenerator pdfGenerator;
  private final ReportUploads reportUploads;
  private final WordPressMediaClient wordPressClient;
  private final NewerReportCheck newerReportCheck;
  private final InvestmentReportMailer mailer;
  private final InvestmentReportPublishingLock publishingLock;
  private final InvestmentReportPublishingProperties properties;

  public InvestmentReportPublishingResult publish(
      final YearMonth month, final Set<String> unrecognisedFilesToReplace) {
    return publishingLock.whileNoOtherPublishRuns(
        lockStillHeld ->
            publishWhileNoOtherPublishRuns(month, unrecognisedFilesToReplace, lockStillHeld),
        refusal -> anotherPublishIsRunning(month, refusal));
  }

  private static InvestmentReportPublishingResult anotherPublishIsRunning(
      YearMonth month, String refusal) {
    var error = "%s, month=%s".formatted(refusal, month);
    log.warn("Nothing published: {}", error);
    return abortedWithoutPublishing(List.of(error));
  }

  private InvestmentReportPublishingResult publishWhileNoOtherPublishRuns(
      YearMonth month, Set<String> unrecognisedFilesToReplace, BooleanSupplier lockStillHeld) {
    log.info(
        "Starting investment report publishing: month={}, unrecognisedFilesToReplace={}",
        month,
        unrecognisedFilesToReplace);

    var navDateErrors = validateNavDates(month);
    if (!navDateErrors.isEmpty()) {
      log.warn("Pre-publish validation failed: {}", navDateErrors);
      return abortedWithoutPublishing(navDateErrors);
    }

    var fundPages =
        newerReportCheck.reasonsNotToPublish(
            configuredReports(), month, unrecognisedFilesToReplace);
    if (!fundPages.refusals().isEmpty()) {
      log.warn(
          "Fund page check refused the publish: month={}, errors={}", month, fundPages.refusals());
      return abortedWithoutPublishing(fundPages.refusals());
    }

    logQuantityWarnings(month);

    var generation = generateReports(month);
    if (!generation.allocationErrors().isEmpty()) {
      log.warn("Allocation validation failed, aborting publish: {}", generation.allocationErrors());
      return abortedWithoutPublishing(generation.allocationErrors());
    }
    if (!generation.errors().isEmpty()) {
      log.warn("Report generation failed, aborting before any upload: {}", generation.errors());
      return abortedWithoutPublishing(generation.errors());
    }
    var pdfs = generation.pdfs();

    var uploadProblems = new PublishProblems();
    var uploads = reportUploads.uploadAll(month, pdfs, fundPages.linkedReports(), uploadProblems);
    if (uploadProblems.any()) {
      uploads.forEach(
          (mapping, upload) ->
              uploadProblems.addLeavingUploadUnlinked(
                  UPLOAD_NOT_LINKED.formatted(mapping.fund().getCode(), upload.sourceUrl()),
                  upload.sourceUrl()));
      log.warn("Uploads failed, no fund pages changed: {}", uploadProblems.lines());
      mailer.alertPartialPublish(month, Map.of(), uploadProblems);
      return abortedWithoutPublishing(uploadProblems.lines());
    }

    var repointProblems = new PublishProblems();
    var publishedUrls =
        repointFundPages(
            month, unrecognisedFilesToReplace, lockStillHeld, uploads, repointProblems);
    if (repointProblems.any()) {
      log.error(
          "Partial publish, some fund pages updated and some not: updated={}, errors={}",
          publishedUrls.keySet(),
          repointProblems.lines());
      mailer.alertPartialPublish(month, publishedUrls, repointProblems);
      return new InvestmentReportPublishingResult(publishedUrls, false, repointProblems.lines());
    }
    if (!lockStillHeld.getAsBoolean()) {
      var lostTheLock = new PublishProblems();
      lostTheLock.add(LOST_THE_LOCK_BEFORE_THE_EMAIL.formatted(month));
      log.error("Pages repointed but the reports not e-mailed: {}", lostTheLock.lines());
      mailer.alertPartialPublish(month, publishedUrls, lostTheLock);
      return new InvestmentReportPublishingResult(publishedUrls, false, lostTheLock.lines());
    }

    var emailErrors = new ArrayList<String>();
    var emailSent = mailer.emailReports(month, pdfs, emailErrors);
    log.info(
        "Investment report publishing completed: publishedFunds={}, emailSent={}",
        publishedUrls.size(),
        emailSent);
    return new InvestmentReportPublishingResult(publishedUrls, emailSent, emailErrors);
  }

  private static InvestmentReportPublishingResult abortedWithoutPublishing(List<String> errors) {
    return new InvestmentReportPublishingResult(Map.of(), false, errors);
  }

  private List<FundReportMapping> configuredReports() {
    return properties.funds().stream().map(FundReportMapping::forFund).toList();
  }

  private void logQuantityWarnings(YearMonth month) {
    for (var mapping : configuredReports()) {
      var quantityWarnings = dataService.validateQuantities(mapping.fund(), month);
      if (!quantityWarnings.isEmpty()) {
        log.warn(
            "Quantity mismatch warnings for {}: {}", mapping.fund().getCode(), quantityWarnings);
      }
    }
  }

  private ReportGeneration generateReports(YearMonth month) {
    var pdfs = new LinkedHashMap<FundReportMapping, byte[]>();
    var errors = new ArrayList<String>();
    var allocationErrors = new ArrayList<String>();
    for (var mapping : configuredReports()) {
      try {
        var context = dataService.getReportData(mapping.fund(), month);
        var allocationError = validateAllocation(mapping.fund().getCode(), context);
        if (allocationError != null) {
          allocationErrors.add(allocationError);
          continue;
        }
        var pdfBytes = pdfGenerator.generatePdf(context);
        pdfs.put(mapping, pdfBytes);
        log.info("Generated PDF: fund={}, size={}bytes", mapping.fund().getCode(), pdfBytes.length);
      } catch (Exception e) {
        log.error("PDF generation failed for {}", mapping.fund().getCode(), e);
        errors.add(
            "PDF generation failed for %s: %s".formatted(mapping.fund().getCode(), e.getMessage()));
      }
    }
    return new ReportGeneration(pdfs, errors, allocationErrors);
  }

  private Map<String, String> repointFundPages(
      YearMonth month,
      Set<String> unrecognisedFilesToReplace,
      BooleanSupplier lockStillHeld,
      Map<FundReportMapping, UploadResult> uploads,
      PublishProblems problems) {
    var publishedUrls = new LinkedHashMap<String, String>();
    for (var entry : uploads.entrySet()) {
      var mapping = entry.getKey();
      var upload = entry.getValue();
      if (!lockStillHeld.getAsBoolean()) {
        lostTheLockBeforeTheRepoint(mapping.fund().getCode(), upload.sourceUrl(), problems);
        continue;
      }
      try {
        wordPressClient.updateAcfReportField(
            mapping.pageSlug(),
            upload.attachmentId(),
            lockStillHeld,
            () -> newerReportCheck.reasonsNotToRepoint(mapping, month, unrecognisedFilesToReplace));
        publishedUrls.put(mapping.fund().getCode(), upload.sourceUrl());
      } catch (Refused refused) {
        problems.addAll(refused.reasonsNotToRepoint());
        problems.addLeavingUploadUnlinked(
            KEPT_THE_REPORT_THE_PAGE_LINKS.formatted(mapping.fund().getCode(), upload.sourceUrl()),
            upload.sourceUrl());
      } catch (LeftUnchanged lockLostBeforeAnyPost) {
        lostTheLockBeforeTheRepoint(mapping.fund().getCode(), upload.sourceUrl(), problems);
      } catch (NotLinked notLinked) {
        problems.addLeavingUploadUnlinked(
            UPDATE_NOT_LINKED.formatted(
                mapping.fund().getCode(), upload.sourceUrl(), notLinked.failedBecause()),
            upload.sourceUrl());
      } catch (LinkUnknown linkUnknown) {
        problems.addAll(linkUnknown.reasonsNotToRepoint());
        problems.add(
            UPDATE_OUTCOME_UNKNOWN.formatted(
                mapping.fund().getCode(), upload.sourceUrl(), linkUnknown.failedBecause()));
      } catch (RuntimeException lookupFailedBeforeAnyPost) {
        log.error(
            "WordPress page lookup failed for {}",
            mapping.fund().getCode(),
            lookupFailedBeforeAnyPost);
        problems.addLeavingUploadUnlinked(
            UPDATE_NOT_LINKED.formatted(
                mapping.fund().getCode(),
                upload.sourceUrl(),
                lookupFailedBeforeAnyPost.getClass().getSimpleName()),
            upload.sourceUrl());
      }
    }
    return publishedUrls;
  }

  private static void lostTheLockBeforeTheRepoint(
      String fundCode, String upload, PublishProblems problems) {
    problems.add(LOST_THE_LOCK_BEFORE_THE_REPOINT.formatted(fundCode));
    problems.addLeavingUploadUnlinked(UPLOAD_NOT_LINKED.formatted(fundCode, upload), upload);
  }

  private List<String> validateNavDates(YearMonth month) {
    var navDates = dataService.findNavDates(properties.funds(), month);
    var errors = new ArrayList<String>();

    var allFundCodes = properties.funds().stream().map(TulevaFund::getCode).toList();
    var missingFunds = allFundCodes.stream().filter(code -> !navDates.containsKey(code)).toList();
    if (!missingFunds.isEmpty()) {
      errors.add("No published NAV data for funds: %s (month=%s)".formatted(missingFunds, month));
      return errors;
    }

    var distinctDates = new LinkedHashSet<>(navDates.values());
    if (distinctDates.size() > 1) {
      errors.add("Inconsistent NAV dates across funds: %s".formatted(navDates));
      return errors;
    }

    var navDate = distinctDates.iterator().next();
    if (navDate.getDayOfMonth() < MIN_END_OF_MONTH_DAY) {
      errors.add(
          "NAV date %s is mid-month (day %d, expected >= %d)"
              .formatted(navDate, navDate.getDayOfMonth(), MIN_END_OF_MONTH_DAY));
    }

    return errors;
  }

  private @Nullable String validateAllocation(String fundCode, InvestmentReportContext context) {
    var pct = context.totalAssetsNavPercent();
    if (pct.compareTo(ALLOCATION_LOWER) < 0 || pct.compareTo(ALLOCATION_UPPER) > 0) {
      return "%s total asset allocation is %.2f%% (expected ~100%%, tolerance ±1.5%%)"
          .formatted(fundCode, pct.movePointRight(2));
    }
    return null;
  }

  private record ReportGeneration(
      Map<FundReportMapping, byte[]> pdfs, List<String> errors, List<String> allocationErrors) {}
}
