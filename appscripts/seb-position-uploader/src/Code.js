// Investment CSV to S3
//
// Polls the funds@tuleva.ee Gmail mailbox for fund position-report attachments
// and uploads them to the tuleva-investment-reports S3 bucket. The Spring Boot
// ReportImportJob in TulevaEE/onboarding-service then pulls those files and
// ingests them into investment_report and investment_fund_position.
// It also uploads a JSON record of each trade order e-mail copy in funds@ to
// order-email-copies/, which OrderEmailCopyImportJob reads into investment_order_email_copy.
//
// Required Apps Script Properties (Project Settings > Script properties):
//   AWS_ACCESS_KEY_ID
//   AWS_SECRET_ACCESS_KEY
//   AWS_REGION (defaults to eu-central-1)
//   DRIVE_SEB_REPORT_FOLDER_ID
//
// Cron entry point: processNewEmails() — run every 5 min via a time-driven trigger.
// Manual helpers:   processHistoricalEmails() (7-day catch-up), dryRun() (no-op preview),
//                   backfillSebConfirmations() (requests an upload of every SEB trade confirmation
//                   since 02.02.2026; the cron run carries it out over as many runs as it needs
//                   and clears the request when done).
//
// Per-thread `S3-Uploaded-Nx` Gmail labels track upload progress so a re-run
// of the cron skips messages that have already been processed.

var S3_BUCKET = "tuleva-investment-reports";
var UPLOAD_LABEL_PREFIX = "S3-Uploaded-";
var SEB_CONFIRMATION_BACKFILL_START = new Date("2026-02-02T00:00:00+02:00");
var SEB_CONFIRMATION_BACKFILL_RESUME_PROPERTY = "SEB_CONFIRMATION_BACKFILL_RESUME_FROM";
var SEB_CONFIRMATION_BACKFILL_REQUESTED_PROPERTY = "SEB_CONFIRMATION_BACKFILL_REQUESTED";
var BACKFILL_TIME_BUDGET_MILLIS = 4 * 60 * 1000;
var DAY_MILLIS = 24 * 60 * 60 * 1000;

var SOURCES = {
    SWEDBANK: {
        senders: ["fundadmin@swedbank.ee"],
        files: [
            {
                pattern: /^TULEVA_PORTFOLIO.*?(\d{8}).*\.csv$/,
                s3Prefix: "portfolio/",
                s3Suffix: ".csv"
            }
        ]
    },
    SEB: {
        senders: ["trustee@seb.ee", "taavi.pertman@tuleva.ee"],
        files: [
            {
                pattern: /^TULEVA_pos_raport_(\d{8})(?:[ _().\-].*)?\.csv$/i,
                s3Prefix: "seb/",
                s3Suffix: "_positions.csv",
                driveKeyword: "tuleva_pos"
            },
            {
                pattern: /^TULEVA_ootel_tehingud_(\d{8})(?:[ _().\-].*)?\.csv$/i,
                s3Prefix: "seb/",
                s3Suffix: "_pending_transactions.csv",
                driveKeyword: "tuleva_ootel"
            }
        ],
        // Filenames arriving from SEB senders that are NOT SEB position reports —
        // e.g. Taavi's internal "{fund} NAV arvutamine {ddmmyyyy}.csv" sheets.
        // Matching files are silently skipped: not uploaded, not alerted on.
        ignorePatterns: [
            /^T\w+\s+NAV\s+arvutamine\s+\d{8}\.csv$/i
        ]
    },
    FT: {
        senders: ["flowtraders@ullink.eu"],
        files: [
            {
                // Flow Traders names the confirmation PDF by allocation id,
                // e.g. "MID9DSWsDs-00.pdf" (confirmed against live FT email, 2026-08).
                // A cancellation can carry the same name as the confirmation it cancels,
                // so the key also holds the e-mail's Gmail id and neither overwrites the other.
                pattern: /^(MID\w+-\d+)\.pdf$/i,
                s3Prefix: "ft-confirmations/",
                s3Suffix: ".pdf",
                binary: true,
                contentType: "application/pdf",
                keyFromCapture: true,
                keyPerEmail: true
            }
        ]
    },
    SEB_CONFIRMATION: {
        senders: ["tehingukinnitus@seb.ee"],
        files: [
            {
                // SEB names its mutual-fund trade confirmation after the trade reference,
                // e.g. "DLA1234567-001.pdf" (the reference is the pending report's "Our ref").
                pattern: /^(DLA\d+-\d+)\.pdf$/i,
                s3Prefix: "seb-confirmations/",
                s3Suffix: ".pdf",
                binary: true,
                contentType: "application/pdf",
                keyFromCapture: true
            }
        ]
    }
};

var RUN_LOCK_WAIT_MS = 10000;

var INLINE_CONFIRMATION_CATCH_UP = {
    since: new Date("2026-11-16T00:00:00+02:00"),
    runsFrom: new Date("2026-11-23T00:00:00+02:00"),
    doneProperty: "INLINE_CONFIRMATION_CATCH_UP_DONE"
};

var FAILED_RUNS_IN_A_ROW_PROPERTY = "failed_runs_in_a_row";
var FAILED_RUNS_IN_A_ROW_BEFORE_SLACK_HEARS = 3;

var scheduledRun = null;

function processNewEmails() {
    if (!runAlone(function () {
        scheduledRun = { failedRunsBefore: failedRunsInARow(), failedRuns: 0, countSaved: false };
        try {
            processEmailsFromDays(2);
            requestTheInlineConfirmationCatchUpOnce(PropertiesService.getScriptProperties(), new Date());
            continueRequestedBackfillUnderTheRunsLock();
        } catch (e) {
            var message = e.message;
            reportFailure(function () {
                notifySlack(":rotating_light: Uncaught error in `processNewEmails` (failed runs in a row: " + scheduledRun.failedRuns + "): `" + message +
                    "`. See Apps Script Executions: https://script.google.com/home/projects/1cpcI-qO0ZcCWqb6XdS0AjxE82N_F3rF926nhxyfgZlu3taeKD5qWLA8l/executions");
            });
            throw e;
        } finally {
            if (scheduledRun.failedRuns === 0) clearTheFailedRunsBefore(scheduledRun.failedRunsBefore);
            scheduledRun = null;
        }
    })) {
        Logger.log("Skipped, another run holds the script lock; the next trigger retries");
    }
}

function failedRunsInARow() {
    try {
        var stored = PropertiesService.getScriptProperties().getProperty(FAILED_RUNS_IN_A_ROW_PROPERTY);
        if (stored === null) return 0;
        var count = Number(stored);
        if (Number.isInteger(count) && count >= 0) return count;
        Logger.log("Failed-run count unreadable, the next failure goes to Slack: stored=" + stored);
    } catch (e) {
        Logger.log("Failed-run count not read, the next failure goes to Slack: error=" + e.message);
    }
    return FAILED_RUNS_IN_A_ROW_BEFORE_SLACK_HEARS - 1;
}

function reportFailure(alert) {
    countFailureOfTheScheduledRun();
    if (scheduledRun && scheduledRun.countSaved && scheduledRun.failedRuns < FAILED_RUNS_IN_A_ROW_BEFORE_SLACK_HEARS) {
        Logger.log("Slack alert held, the next run retries the same e-mails: failedRunsInARow=" + scheduledRun.failedRuns);
        return;
    }
    alert();
}

function countFailureOfTheScheduledRun() {
    if (!scheduledRun || scheduledRun.failedRuns > 0) return;
    scheduledRun.failedRuns = scheduledRun.failedRunsBefore + 1;
    scheduledRun.countSaved = savedFailedRunsInARow(scheduledRun.failedRuns);
}

function savedFailedRunsInARow(count) {
    try {
        PropertiesService.getScriptProperties().setProperty(FAILED_RUNS_IN_A_ROW_PROPERTY, String(count));
        return true;
    } catch (e) {
        Logger.log("Failed-run count not saved, the failure goes to Slack: failedRunsInARow=" + count + ", error=" + e.message);
        return false;
    }
}

function clearTheFailedRunsBefore(failedRunsBefore) {
    if (failedRunsBefore === 0) return;
    try {
        var props = PropertiesService.getScriptProperties();
        if (failedRunsBefore >= FAILED_RUNS_IN_A_ROW_BEFORE_SLACK_HEARS) {
            if (!notifySlack(":white_check_mark: `processNewEmails` completed again after " + failedRunsBefore + " failed runs in a row. " +
                "Runs retry the e-mails of the last 2 days; for an older one that failed meanwhile, run processHistoricalEmails")) return;
            props.deleteProperty(FAILED_RUNS_IN_A_ROW_PROPERTY);
            props.deleteProperty(DRIVE_ALERTS_PROPERTY);
            props.deleteProperty(ORDER_EMAIL_COPY_ALERTS_PROPERTY);
            return;
        }
        props.deleteProperty(FAILED_RUNS_IN_A_ROW_PROPERTY);
    } catch (e) {
        Logger.log("Failed-run count not cleared: failedRunsBefore=" + failedRunsBefore + ", error=" + e.message);
    }
}

function requestTheInlineConfirmationCatchUpOnce(props, now) {
    var catchUp = INLINE_CONFIRMATION_CATCH_UP;
    if (now < catchUp.runsFrom || props.getProperty(catchUp.doneProperty) !== null) return;
    if (!backfillRequested(props)) {
        props.setProperty(SEB_CONFIRMATION_BACKFILL_RESUME_PROPERTY, catchUp.since.toISOString());
        requestBackfill(props);
    }
    props.setProperty(catchUp.doneProperty, now.toISOString());
}

function processHistoricalEmails() {
    runAloneOrRefuse("processHistoricalEmails", function () {
        processEmailsFromDays(7);
    });
}

var LONGEST_CATCH_UP_DAYS = 30;

function processHistoricalEmails30Days() {
    runAloneOrRefuse("processHistoricalEmails30Days", function () {
        processEmailsFromDays(LONGEST_CATCH_UP_DAYS);
    });
}

function runAlone(run) {
    var lock = LockService.getScriptLock();
    if (!lock.tryLock(RUN_LOCK_WAIT_MS)) return false;
    try {
        run();
    } finally {
        lock.releaseLock();
    }
    return true;
}

function runAloneOrRefuse(name, run) {
    if (!runAlone(run)) {
        throw new Error("Run refused, another run holds the script lock; run it again in a minute: run=" + name);
    }
}

function backfillSebConfirmations() {
    requestBackfill(PropertiesService.getScriptProperties());
    Logger.log("SEB confirmation backfill requested: the next cron run of processNewEmails starts it.");
}

function continueRequestedBackfillUnderTheRunsLock() {
    var props = PropertiesService.getScriptProperties();
    if (backfillRequested(props)) runBackfill(props);
}

function runBackfill(props) {
    var startedAt = new Date();
    var source = SOURCES.SEB_CONFIRMATION;
    var resumeFrom = props.getProperty(SEB_CONFIRMATION_BACKFILL_RESUME_PROPERTY);
    var uploadedUntil = resumeFrom ? new Date(resumeFrom) : SEB_CONFIRMATION_BACKFILL_START;
    var searchQuery = gmailSearchQuery(daysToReach(uploadedUntil, startedAt), source.senders);
    var queue = backfillQueue(GmailApp.search(searchQuery), source, uploadedUntil);
    Logger.log("Backfilling SEB trade confirmations: query=" + searchQuery +
        ", resumeFrom=" + uploadedUntil.toISOString() + ", messages=" + queue.length);

    var uploaded = 0;
    for (var i = 0; i < queue.length; i++) {
        if (backfillTimeIsUp(startedAt, new Date())) {
            Logger.log("Backfill paused: uploaded=" + uploaded + ", remaining=" + (queue.length - i) +
                ", resumeFrom=" + uploadedUntil.toISOString() + ". The next cron run continues from there.");
            return;
        }
        uploaded += uploadMatchingAttachments(queue[i], source).uploaded;
        uploadedUntil = queue[i].getDate();
        props.setProperty(SEB_CONFIRMATION_BACKFILL_RESUME_PROPERTY, uploadedUntil.toISOString());
    }
    finishBackfill(props);
    Logger.log("Backfill complete: uploaded=" + uploaded);
}

function requestBackfill(props) {
    props.setProperty(SEB_CONFIRMATION_BACKFILL_REQUESTED_PROPERTY, "yes");
}

function backfillRequested(props) {
    return props.getProperty(SEB_CONFIRMATION_BACKFILL_REQUESTED_PROPERTY) !== null;
}

function finishBackfill(props) {
    props.deleteProperty(SEB_CONFIRMATION_BACKFILL_RESUME_PROPERTY);
    props.deleteProperty(SEB_CONFIRMATION_BACKFILL_REQUESTED_PROPERTY);
}

function backfillQueue(threads, source, uploadedUntil) {
    return threads
        .reduce(function (messages, thread) { return messages.concat(messagesFrom(thread.getMessages(), source)); }, [])
        .filter(function (message) { return message.getDate().getTime() >= uploadedUntil.getTime(); })
        .sort(function (a, b) { return a.getDate().getTime() - b.getDate().getTime(); });
}

function backfillTimeIsUp(startedAt, now) {
    return now.getTime() - startedAt.getTime() >= BACKFILL_TIME_BUDGET_MILLIS;
}

function messagesFrom(messages, source) {
    return messages.filter(function (message) { return getSourceForSender(message.getFrom()) === source; });
}

function processEmailsFromDays(days, options) {
    options = options || {};
    var minMessageDate = options.minMessageDate || null;

    var searchQuery = gmailSearchQuery(days);
    Logger.log("Searching with query: " + searchQuery + (minMessageDate ? ", minMessageDate=" + minMessageDate.toISOString() : ""));

    var threads = GmailApp.search(searchQuery);
    Logger.log("Found " + threads.length + " email threads");

    var scan = scanEarlierUploads(threads, minMessageDate);
    try {
        uploadToS3ThenSaveToDriveEvenIfAnUploadFails(threads, days, minMessageDate, scan);
    } finally {
        uploadOrderEmailCopies(days);
    }

    Logger.log("Processing complete");
}

var ORDER_EMAIL_COPY_PREFIX = "order-email-copies/";
var ORDER_EMAIL_COPY_PROPERTY_PREFIX = "order_email_copy:";
var ORDER_EMAIL_COPY_ALERTS_PROPERTY = "order_email_copy_alerts_today";
var ORDER_EMAIL_SENDER_DOMAIN = "@tuleva.ee";
var ISIN_PATTERN = /^[A-Z]{2}[A-Z0-9]{9}[0-9]$/;

var ORDER_FILES = [
    { pattern: /^FT_ETF_orders_\d{8}(?:_\d+)?\.xlsx$/i, orderRows: orderRowsOfWorkbook },
    { pattern: /^SEB_ETF_tehingud_\d{8}(?:_\d+)?\.xlsx$/i, orderRows: orderRowsOfWorkbook },
    { pattern: /^SEB_FUND_ORDERS_\d{8}(?:_\d+)?\.csv$/i, orderRows: orderRowsOfCsv }
];

function orderEmailCopyQuery(days) {
    return "{to:" + FUNDS_MAILBOX + " cc:" + FUNDS_MAILBOX + "} has:attachment newer_than:" + days + "d";
}

function uploadOrderEmailCopies(days) {
    try {
        GmailApp.search(orderEmailCopyQuery(days)).forEach(function (thread) {
            messagesOfThreadOrNone(thread).forEach(uploadOrderEmailCopyWithoutStoppingTheOthers);
        });
    } catch (e) {
        Logger.log("Order e-mail copies not searched: error=" + e.message);
        reportFailure(function () {
            notifyOrderEmailCopyProblemOncePerDay("order e-mail copies could not be searched in funds@: `" + e.message + "`");
        });
    }
}

function messagesOfThreadOrNone(thread) {
    try {
        return thread.getMessages();
    } catch (e) {
        Logger.log("Order e-mail copies of a thread not read: threadId=" + gmailIdOrUnknown(thread) + ", error=" + e.message);
        countFailureOfTheScheduledRun();
        return [];
    }
}

function uploadOrderEmailCopyWithoutStoppingTheOthers(message) {
    var messageId = gmailIdOrUnknown(message);
    var record;
    try {
        if (isUploadedOrderEmailCopy(messageId) || !isOrderEmail(message)) return;
        record = orderEmailCopyRecord(message);
    } catch (e) {
        Logger.log("Order e-mail copy not uploaded: messageId=" + messageId + ", error=" + e.message);
        countFailureOfTheScheduledRun();
        return;
    }
    try {
        uploadToS3(S3_BUCKET, ORDER_EMAIL_COPY_PREFIX + record.gmailId + ".json", JSON.stringify(record), "application/json");
    } catch (e) {
        Logger.log("Order e-mail copy not uploaded: messageId=" + messageId + ", error=" + e.message);
        reportFailure(function () {
            notifyOrderEmailCopyProblemOncePerDay("an order e-mail copy in funds@ did not reach S3: `" + e.message + "`. Each run retries the e-mails of the last 2 days");
        });
        return;
    }
    Logger.log("Uploaded order e-mail copy: messageId=" + messageId + ", key=" + ORDER_EMAIL_COPY_PREFIX + record.gmailId + ".json");
    recordUploadedOrderEmailCopy(record);
}

function isUploadedOrderEmailCopy(messageId) {
    return PropertiesService.getScriptProperties().getProperty(ORDER_EMAIL_COPY_PROPERTY_PREFIX + messageId) !== null;
}

function recordUploadedOrderEmailCopy(record) {
    try {
        PropertiesService.getScriptProperties().setProperty(ORDER_EMAIL_COPY_PROPERTY_PREFIX + record.gmailId,
            JSON.stringify({ date: record.sentAt, id: record.gmailId }));
    } catch (e) {
        Logger.log("Order e-mail copy record not saved, the next run uploads it again: messageId=" + record.gmailId + ", error=" + e.message);
    }
}

function isOrderEmail(message) {
    return isFromTuleva(message.getFrom()) && regularAttachmentsOf(message).some(function (a) { return orderFileOf(a.getName()) !== null; });
}

function isFromTuleva(sender) {
    var address = addressOf(sender);
    return address.length > ORDER_EMAIL_SENDER_DOMAIN.length &&
        address.slice(-ORDER_EMAIL_SENDER_DOMAIN.length) === ORDER_EMAIL_SENDER_DOMAIN;
}

function orderFileOf(name) {
    return ORDER_FILES.find(function (file) { return file.pattern.test(name); }) || null;
}

function orderEmailCopyRecord(message) {
    return {
        gmailId: message.getId(),
        sentAt: message.getDate().toISOString(),
        from: addressOf(message.getFrom()),
        to: addressesIn(message.getTo()),
        cc: addressesIn(message.getCc()),
        subject: message.getSubject(),
        attachments: regularAttachmentsOf(message).map(attachmentRecord),
        listUnsubscribe: message.getHeader("List-Unsubscribe") !== "",
        unsubscribeLink: hasUnsubscribeLink(message.getBody())
    };
}

function attachmentRecord(attachment) {
    var orderFile = orderFileOf(attachment.getName());
    return {
        name: attachment.getName(),
        sha256: sha256Hex(attachment.getBytes()),
        orderRows: orderFile ? orderFile.orderRows(attachment) : null
    };
}

function addressesIn(header) {
    return (header.match(/[^\s<>,;"]+@[^\s<>,;"]+/g) || []).map(function (address) { return address.toLowerCase(); });
}

function hasUnsubscribeLink(body) {
    return /<a\b[^>]*>(?:(?!<\/a>)[\s\S])*unsubscribe/i.test(body) || /https?:\/\/[^\s"'<>]*unsub/i.test(body);
}

function orderRowsOfCsv(attachment) {
    return csvOrderRows(attachment.getDataAsString());
}

function csvOrderRows(text) {
    return text.split(/\r?\n/).filter(function (line) {
        return line.split(";").some(isIsin);
    }).length;
}

function orderRowsOfWorkbook(attachment) {
    try {
        return xlsxOrderRows(Utilities.unzip(attachment.copyBlob().setContentType("application/zip")));
    } catch (e) {
        Logger.log("Order rows not counted, the workbook was not read: file=" + attachment.getName() + ", error=" + e.message);
        return null;
    }
}

function xlsxOrderRows(entries) {
    var sheet = zipEntryText(entries, "xl/worksheets/sheet1.xml");
    if (sheet === null) return null;
    var sharedStrings = xmlElements(zipEntryText(entries, "xl/sharedStrings.xml") || "", "si").map(textOfRuns);
    return xmlElements(sheet, "row").filter(function (row) {
        return cellTexts(row, sharedStrings).some(isIsin);
    }).length;
}

function zipEntryText(entries, name) {
    var entry = entries.find(function (e) { return e.getName() === name; });
    return entry ? entry.getDataAsString() : null;
}

function xmlElements(xml, tag) {
    var pattern = new RegExp("<" + tag + "\\b[^>]*?(?:\\/>|>([\\s\\S]*?)<\\/" + tag + ">)", "g");
    var contents = [];
    var match;
    while ((match = pattern.exec(xml)) !== null) contents.push(match[1] || "");
    return contents;
}

function textOfRuns(xml) {
    var pattern = /<t\b[^>]*>([\s\S]*?)<\/t>/g;
    var text = "";
    var match;
    while ((match = pattern.exec(xml)) !== null) text += match[1];
    return text;
}

function cellTexts(rowXml, sharedStrings) {
    var pattern = /<c\b([^>]*?)(?:\/>|>([\s\S]*?)<\/c>)/g;
    var texts = [];
    var match;
    while ((match = pattern.exec(rowXml)) !== null) {
        var type = (match[1].match(/\bt="([^"]*)"/) || [])[1];
        var content = match[2] || "";
        var value = (content.match(/<v>([\s\S]*?)<\/v>/) || [])[1];
        if (type === "s") texts.push(sharedStrings[parseInt(value, 10)] || "");
        else if (type === "inlineStr") texts.push(textOfRuns(content));
        else texts.push(value || "");
    }
    return texts;
}

function isIsin(text) {
    return ISIN_PATTERN.test(text.trim());
}

function notifyOrderEmailCopyProblemOncePerDay(problem) {
    return notifyOncePerDay(ORDER_EMAIL_COPY_ALERTS_PROPERTY, problem,
        ":warning: " + problem + ". The investment ops dashboard's after-check compares these copies with its confirmations.");
}

function uploadToS3ThenSaveToDriveEvenIfAnUploadFails(threads, days, minMessageDate, scan) {
    try {
        refuseS3UploadsAfterAnIncompleteScan(scan);
        uploadThreadsToS3(threads, minMessageDate, scan.newestUploaded);
    } finally {
        saveReportsToDrive(threads, days, scan);
    }
}

function uploadThreadsToS3(threads, minMessageDate, newestUploaded) {
    // Process oldest threads first so the newest thread's upload wins on S3.
    for (var i = threads.length - 1; i >= 0; i--) {
        processThread(threads[i], minMessageDate, newestUploaded);
    }
}

function gmailSearchQuery(days, senders) {
    var query = "to:funds@tuleva.ee has:attachment newer_than:" + days + "d";
    return senders ? query + " from:(" + senders.join(" OR ") + ")" : query;
}

function daysToReach(start, now) {
    return Math.ceil((now.getTime() - start.getTime()) / DAY_MILLIS) + 1;
}

function processThread(thread, minMessageDate, newestUploaded) {
    var messages = thread.getMessages();
    var uploadCount = getUploadCount(thread);
    var matchingCount = 0;
    for (var j = 0; j < messages.length; j++) {
        var message = messages[j];
        if (!isMessageWithinWindow(message.getDate(), minMessageDate)) continue;
        if (messageHasMatchingAttachments(message)) {
            matchingCount++;
            if (shouldProcessMessage(matchingCount, uploadCount)) {
                processMessage(message, thread, newestUploaded);
            }
        }
    }
}

function isMessageWithinWindow(messageDate, minMessageDate) {
    if (!minMessageDate) return true;
    return messageDate.getTime() >= minMessageDate.getTime();
}

function shouldProcessMessage(matchingMessageIndex, currentUploadCount) {
    return matchingMessageIndex > currentUploadCount;
}

function parseUploadCountFromLabelNames(labelNames) {
    for (var i = 0; i < labelNames.length; i++) {
        if (labelNames[i].indexOf(UPLOAD_LABEL_PREFIX) === 0) {
            var countStr = labelNames[i].replace(UPLOAD_LABEL_PREFIX, "").replace("x", "");
            return parseInt(countStr, 10) || 0;
        }
    }
    return 0;
}

function formatUploadLabelName(count) {
    return UPLOAD_LABEL_PREFIX + count + "x";
}

function partitionFilenamesByMatch(source, filenames) {
    var matched = [];
    var unmatched = [];
    for (var i = 0; i < filenames.length; i++) {
        if (isIgnoredFilename(source, filenames[i])) continue;
        if (getFileConfigAndDate(source, filenames[i])) {
            matched.push(filenames[i]);
        } else {
            unmatched.push(filenames[i]);
        }
    }
    return { matched: matched, unmatched: unmatched };
}

function isIgnoredFilename(source, filename) {
    var patterns = source.ignorePatterns || [];
    for (var i = 0; i < patterns.length; i++) {
        if (patterns[i].test(filename)) return true;
    }
    return false;
}

function shouldAlertOnUnmatched(sender, matchedCount, unmatchedFilenames) {
    if (addressOf(sender) !== FUNDS_MAILBOX) {
        return unmatchedFilenames.length > 0;
    }
    return unmatchedFilenames.some(looksLikeAMisnamedPositionReport);
}

function looksLikeAMisnamedPositionReport(filename) {
    return /^TULEVA_/i.test(filename);
}

function shouldNotifyAboutSkipped(messageId, filenames, alreadyNotified) {
    return !(dedupKeyFor(messageId, filenames) in alreadyNotified);
}

var SKIPPED_NOTIFIED_PROPERTY_PREFIX = "skipped_notified:";

function dedupKeyFor(messageId, filenames) {
    var sortedNames = filenames.slice().sort().join(",");
    return SKIPPED_NOTIFIED_PROPERTY_PREFIX + messageId + ":" + simpleHash(sortedNames);
}

function formatUnmatchedAttachmentAlert(sender, unmatchedFilenames, matchedCount, dedupKey) {
    var prefix = matchedCount > 0
        ? ":warning: SEB email contains UNMATCHED attachments (alongside " + matchedCount + " matched). "
        : ":warning: SEB email skipped — no attachments matched. ";
    return prefix + "Sender: `" + sender +
        "`. Unmatched files: `" + unmatchedFilenames.join(",") +
        "`. Probably a new filename variant — check the regex in `appscripts/seb-position-uploader/src/Code.js`. " +
        "(To re-alert while the e-mail is " + LONGEST_CATCH_UP_DAYS + " days old or younger: delete the `" + dedupKey + "` Script Property.)";
}

function simpleHash(str) {
    var h = 0;
    for (var i = 0; i < str.length; i++) {
        h = ((h << 5) - h) + str.charCodeAt(i);
        h |= 0;
    }
    return (h >>> 0).toString(16);
}

function messageHasMatchingAttachments(message) {
    var sender = message.getFrom();
    var source = sourceOf(message);
    if (!source) return false;

    var matched = partitionFilenamesByMatch(source, namesOf(message.getAttachments())).matched;
    var unmatched = partitionFilenamesByMatch(source, namesOf(regularAttachmentsOf(message))).unmatched;

    Logger.log("Attachments from known sender: sender=" + sender +
        ", matched=[" + matched.join(",") +
        "], unmatched=[" + unmatched.join(",") + "]");

    if (shouldAlertOnUnmatched(sender, matched.length, unmatched) && isWithinTheLongestCatchUp(message.getDate(), new Date())) {
        notifyOnceForUnmatchedAttachments(message.getId(), sender, unmatched, matched.length);
    }
    return matched.length > 0;
}

function regularAttachmentsOf(message) {
    return message.getAttachments({ includeInlineImages: false });
}

function namesOf(attachments) {
    return attachments.map(function (a) { return a.getName(); });
}

function isWithinTheLongestCatchUp(messageDate, now) {
    return now.getTime() - messageDate.getTime() <= LONGEST_CATCH_UP_DAYS * DAY_MILLIS;
}

function notifyOnceForUnmatchedAttachments(messageId, sender, unmatchedFilenames, matchedCount) {
    var props = PropertiesService.getScriptProperties();
    var key = dedupKeyFor(messageId, unmatchedFilenames);
    var alreadyNotified = {};
    if (props.getProperty(key)) alreadyNotified[key] = props.getProperty(key);

    if (!shouldNotifyAboutSkipped(messageId, unmatchedFilenames, alreadyNotified)) return;

    var logPrefix = matchedCount > 0
        ? "WARNING: Known sender with mixed matched (" + matchedCount + ") + unmatched attachments: "
        : "WARNING: Known sender but no attachments matched any pattern: ";
    Logger.log(logPrefix + "sender=" + sender + ", unmatched=" + unmatchedFilenames.join(",") + ", messageId=" + messageId);
    if (!notifySlack(formatUnmatchedAttachmentAlert(sender, unmatchedFilenames, matchedCount, key))) return;
    props.setProperty(key, new Date().toISOString());
}

function notifySlack(message) {
    try {
        var webhookUrl = PropertiesService.getScriptProperties().getProperty("SLACK_WEBHOOK_URL");
        if (!webhookUrl) {
            Logger.log("Slack alert not sent, SLACK_WEBHOOK_URL not configured: message=" + message);
            return false;
        }
        var response = UrlFetchApp.fetch(webhookUrl, {
            method: "post",
            contentType: "application/json",
            payload: JSON.stringify({ text: "*Investment CSV to S3*: " + message }),
            muteHttpExceptions: true,
        });
        var code = response.getResponseCode();
        if (code < 200 || code >= 300) {
            Logger.log("Slack webhook non-2xx: status=" + code + ", body=" + response.getContentText());
            return false;
        }
        return true;
    } catch (e) {
        Logger.log("Slack alert failed: error=" + e.message);
        return false;
    }
}

function processMessage(message, thread, newestUploaded) {
    var source = sourceOf(message);

    if (!source) {
        return;
    }

    if (uploadMatchingAttachments(message, source, newestUploaded).handled > 0) {
        incrementUploadLabel(thread);
    }
}

function uploadMatchingAttachments(message, source, newestUploaded) {
    var attachments = message.getAttachments();
    var counts = { uploaded: 0, handled: 0 };
    var emailSource = emailSourceOf(message);
    var keysWithAPlainAttachment = keysOfAttachmentsWithoutUsEnding(source, attachments, emailSource);

    for (var k = 0; k < attachments.length; k++) {
        var attachment = attachments[k];
        var filename = attachment.getName();

        var result = getFileConfigAndDate(source, filename);
        if (result) {
            var s3Key = s3KeyFor(result, emailSource);
            var datedReport = !result.fileConfig.keyFromCapture;
            if (isSebUsCopyBesideItsPlainReport(result.fileConfig, filename, s3Key, keysWithAPlainAttachment)) {
                Logger.log("S3 upload skipped, the e-mail also has the report without the _US ending: file=" + filename + ", key=" + s3Key + ", messageId=" + emailSource.id);
                counts.handled++;
                continue;
            }
            if (datedReport && isReplacedByNewerEmail(s3Key, emailSource, newestUploaded)) {
                Logger.log("S3 upload skipped, the file holds a newer e-mail's report: file=" + filename + ", key=" + s3Key + ", messageId=" + emailSource.id);
                counts.handled++;
                continue;
            }
            var content = isBinaryFileConfig(result.fileConfig) ? attachment.getBytes() : attachment.getDataAsString();

            try {
                uploadToS3(S3_BUCKET, s3Key, content, resolveContentType(result.fileConfig));
                Logger.log("Uploaded to S3: file=" + filename + ", bucket=" + S3_BUCKET + ", key=" + s3Key);
                counts.uploaded++;
                counts.handled++;
            } catch (e) {
                Logger.log("S3 upload failed: file=" + filename + ", bucket=" + S3_BUCKET + ", key=" + s3Key + ", error=" + e.message);
                throw e;
            }
            if (datedReport) {
                rememberNewest(newestUploaded, s3Key, emailSource);
                recordEmailSourceAfterUpload(s3Key, emailSource);
            }
        }
    }

    return counts;
}

function isSebUsCopyBesideItsPlainReport(fileConfig, filename, s3Key, keysWithAPlainAttachment) {
    return Boolean(fileConfig.driveKeyword) && isUsCopyName(nameWithoutTheSendersVersionSuffix(filename)) && keysWithAPlainAttachment.indexOf(s3Key) !== -1;
}

function keysOfAttachmentsWithoutUsEnding(source, attachments, emailSource) {
    var keys = [];
    attachments.forEach(function (attachment) {
        var result = getFileConfigAndDate(source, attachment.getName());
        if (result && !isUsCopyName(nameWithoutTheSendersVersionSuffix(attachment.getName()))) keys.push(s3KeyFor(result, emailSource));
    });
    return keys;
}

var REPORT_SOURCE_PROPERTY_PREFIX = "report_source:";
var RECORD_KEEP_DAYS = 45;

function emailSourceOf(message) {
    return { date: message.getDate().toISOString(), id: message.getId() };
}

function isReplacedByNewerEmail(s3Key, emailSource, newestUploaded) {
    var recorded = PropertiesService.getScriptProperties().getProperty(REPORT_SOURCE_PROPERTY_PREFIX + s3Key);
    if (isOlderThanCurrentSource(emailSource, parseEmailSource(s3Key, recorded))) return true;
    return Boolean(newestUploaded) && isOlderThanCurrentSource(emailSource, newestUploaded[s3Key] || null);
}

function rememberNewest(newestUploaded, s3Key, emailSource) {
    if (!newestUploaded) return;
    var current = newestUploaded[s3Key] || null;
    if (!current || isOlderThanCurrentSource(current, emailSource)) newestUploaded[s3Key] = emailSource;
}

function parseEmailSource(s3Key, recorded) {
    if (!recorded) return null;
    try {
        return JSON.parse(recorded);
    } catch (e) {
        Logger.log("Unreadable e-mail record ignored: key=" + s3Key + ", value=" + recorded);
        return null;
    }
}

function recordEmailSource(s3Key, emailSource) {
    var props = PropertiesService.getScriptProperties();
    props.setProperty(REPORT_SOURCE_PROPERTY_PREFIX + s3Key, JSON.stringify(emailSource));
    try {
        forgetOldRecords(props, new Date());
    } catch (e) {
        Logger.log("Old records not pruned: error=" + e.message);
    }
}

var NOTHING_UNREAD = -Infinity;
var UNREAD_AT_AN_UNKNOWN_TIME = Infinity;

function scanEarlierUploads(threads, minMessageDate) {
    var scan = { newestUploaded: {}, newestUnreadMessageTime: NOTHING_UNREAD, firstUnreadError: null };
    threads.forEach(function (thread) {
        try {
            scanEarlierUploadsOfThread(thread, minMessageDate, scan);
        } catch (e) {
            Logger.log("Earlier uploads of a thread not read: threadId=" + gmailIdOrUnknown(thread) + ", error=" + e.message);
            noteUnread(scan, UNREAD_AT_AN_UNKNOWN_TIME, e);
        }
    });
    return scan;
}

function scanEarlierUploadsOfThread(thread, minMessageDate, scan) {
    var uploadCount = getUploadCount(thread);
    var matchingCount = 0;
    var afterAnUnreadMessage = false;
    var messages = thread.getMessages();
    for (var j = 0; j < messages.length && matchingCount < uploadCount; j++) {
        try {
            if (!isMessageWithinWindow(messages[j].getDate(), minMessageDate)) continue;
            var keys = datedReportKeysOf(messages[j]);
            if (keys === null) continue;
            matchingCount++;
            var emailSource = emailSourceOf(messages[j]);
            keys.forEach(function (key) { rememberNewest(scan.newestUploaded, key, emailSource); });
            if (!afterAnUnreadMessage) keys.forEach(function (key) { recordEmailSourceIfNewer(key, emailSource); });
        } catch (e) {
            Logger.log("Earlier upload not read: messageId=" + gmailIdOrUnknown(messages[j]) + ", error=" + e.message);
            noteUnread(scan, timeOfOrUnknown(messages[j]), e);
            afterAnUnreadMessage = true;
        }
    }
}

function noteUnread(scan, messageTime, e) {
    scan.newestUnreadMessageTime = Math.max(scan.newestUnreadMessageTime, messageTime);
    if (!scan.firstUnreadError) scan.firstUnreadError = e.message;
}

function timeOfOrUnknown(message) {
    try {
        return message.getDate().getTime();
    } catch (e) {
        return UNREAD_AT_AN_UNKNOWN_TIME;
    }
}

function refuseS3UploadsAfterAnIncompleteScan(scan) {
    if (scan.newestUnreadMessageTime === NOTHING_UNREAD) return;
    throw new Error("S3 pass not run, earlier uploads not fully read: error=" + scan.firstUnreadError);
}

function isNewerThanEveryUnreadUpload(emailSource, scan) {
    return !scan || new Date(emailSource.date).getTime() > scan.newestUnreadMessageTime;
}

function datedReportKeysOf(message) {
    var source = sourceOf(message);
    if (!source) return null;
    var attachments = message.getAttachments();
    var matched = false;
    var keys = [];
    for (var i = 0; i < attachments.length; i++) {
        var filename = attachments[i].getName();
        if (isIgnoredFilename(source, filename)) continue;
        var result = getFileConfigAndDate(source, filename);
        if (!result) continue;
        matched = true;
        if (!result.fileConfig.keyFromCapture) {
            keys.push(result.fileConfig.s3Prefix + result.keyStem + result.fileConfig.s3Suffix);
        }
    }
    return matched ? keys : null;
}

function recordEmailSourceIfNewer(s3Key, emailSource) {
    try {
        var recorded = PropertiesService.getScriptProperties().getProperty(REPORT_SOURCE_PROPERTY_PREFIX + s3Key);
        var current = parseEmailSource(s3Key, recorded);
        if (current && !isOlderThanCurrentSource(current, emailSource)) return;
        recordEmailSource(s3Key, emailSource);
    } catch (e) {
        Logger.log("E-mail record of an earlier upload not saved: key=" + s3Key + ", error=" + e.message);
    }
}

function recordEmailSourceAfterUpload(s3Key, emailSource) {
    try {
        recordEmailSource(s3Key, emailSource);
    } catch (e) {
        Logger.log("E-mail record not saved, the upload itself went through: key=" + s3Key + ", error=" + e.message);
    }
}

var DRIVE_FOLDER_PROPERTY = "DRIVE_SEB_REPORT_FOLDER_ID";
var DRIVE_ALERTS_PROPERTY = "drive_alerts_today";

function saveReportsToDrive(threads, days, scan) {
    try {
        var props = PropertiesService.getScriptProperties();
        var folderId = props.getProperty(DRIVE_FOLDER_PROPERTY);
        if (!folderId) {
            Logger.log("Drive copy skipped, folder Script Property not set: property=" + DRIVE_FOLDER_PROPERTY);
            notifyDriveProblemOncePerDay("SEB reports are not saved to Drive: the Script Property " + DRIVE_FOLDER_PROPERTY + " is not set");
            return;
        }
        var folder = DriveApp.getFolderById(folderId);
        var minMessageDate = new Date(Date.now() - days * DAY_MILLIS);
        saveToDriveNewestFirst(threads, folder, scan, minMessageDate);
    } catch (e) {
        Logger.log("Drive copy run failed: error=" + e.message);
        reportFailure(function () {
            notifyDriveProblemOncePerDay("SEB reports could not be saved to Drive: `" + e.message + "`");
        });
    }
}

function saveThreadToDrive(thread, folder, scan, minMessageDate) {
    saveToDriveNewestFirst([thread], folder, scan, minMessageDate);
}

function saveToDriveNewestFirst(threads, folder, scan, minMessageDate) {
    var inWindow = messagesInWindowNewestFirst(threads, minMessageDate);
    var aNewerMessageIsUnread = inWindow.orderUnknown;
    var reportsTriedThisRun = {};
    inWindow.queued.forEach(function (entry) {
        if (aNewerMessageIsUnread) {
            Logger.log("Drive copy skipped, a newer message could not be read: messageId=" + entry.emailSource.id);
            return;
        }
        var reports = driveReportsOfReadableMessage(entry.message, entry.emailSource);
        if (reports === null) {
            aNewerMessageIsUnread = true;
            return;
        }
        reports.forEach(function (report) {
            if (isUsCopyName(nameWithoutTheSendersVersionSuffix(report.attachment.getName()))) {
                saveReportToDriveWithoutStoppingTheOthers(folder, report, scan);
                return;
            }
            var key = driveReportKeyOf(report);
            if (reportsTriedThisRun[key]) {
                Logger.log("Drive copy skipped, a newer e-mail of the report was tried this run: file=" + report.attachment.getName() + ", messageId=" + report.emailSource.id);
                return;
            }
            reportsTriedThisRun[key] = true;
            saveReportToDriveWithoutStoppingTheOthers(folder, report, scan);
        });
    });
}

function messagesInWindowNewestFirst(threads, minMessageDate) {
    var queued = [];
    var orderUnknown = false;
    threads.forEach(function (thread) {
        var messages = messagesOfThreadOrNull(thread);
        if (messages === null) {
            orderUnknown = true;
            return;
        }
        messages.forEach(function (message) {
            var emailSource = emailSourceOrNullIfUnread(message);
            if (emailSource === null) {
                orderUnknown = true;
                return;
            }
            if (isMessageWithinWindow(new Date(emailSource.date), minMessageDate)) queued.push({ message: message, emailSource: emailSource });
        });
    });
    queued.sort(newestFirst);
    return { queued: queued, orderUnknown: orderUnknown };
}

function emailSourceOrNullIfUnread(message) {
    try {
        return emailSourceOf(message);
    } catch (e) {
        Logger.log("Drive copy failed, the time or Gmail id of a message not read: error=" + e.message);
        notifyDriveCopyFailed(e);
        return null;
    }
}

function newestFirst(one, other) {
    if (isOlderThanCurrentSource(one.emailSource, other.emailSource)) return 1;
    if (isOlderThanCurrentSource(other.emailSource, one.emailSource)) return -1;
    return 0;
}

function driveReportKeyOf(report) {
    return report.fileConfig.s3Prefix + report.reportDate + report.fileConfig.s3Suffix;
}

function messagesOfThreadOrNull(thread) {
    try {
        return thread.getMessages();
    } catch (e) {
        Logger.log("Drive copy failed, thread not read: threadId=" + gmailIdOrUnknown(thread) + ", error=" + e.message);
        notifyDriveCopyFailed(e);
        return null;
    }
}

function driveReportsOfReadableMessage(message, emailSource) {
    try {
        return driveReportsOf(message, emailSource);
    } catch (e) {
        Logger.log("Drive copy failed, message not read: messageId=" + emailSource.id + ", error=" + e.message);
        notifyDriveCopyFailed(e);
        return null;
    }
}

function gmailIdOrUnknown(threadOrMessage) {
    try {
        return threadOrMessage.getId();
    } catch (e) {
        return "unknown";
    }
}

function saveReportToDriveWithoutStoppingTheOthers(folder, report, scan) {
    try {
        if (!isNewerThanEveryUnreadUpload(report.emailSource, scan)) {
            Logger.log("Drive copy skipped, an unread earlier upload may be newer: file=" + report.attachment.getName() + ", messageId=" + report.emailSource.id);
            return;
        }
        if (report.usCopyBesideItsPlainReport) {
            Logger.log("Drive copy skipped, the e-mail's report without the _US ending is used instead: file=" + report.attachment.getName() + ", messageId=" + report.emailSource.id);
            alertOnceAboutUsCopyName(report.attachment.getName(), report.emailSource, US_COPY_BESIDE_ITS_PLAIN_REPORT_ADVICE);
            return;
        }
        saveReportToDrive(folder, report.attachment, report.fileConfig, report.reportDate, report.emailSource, scan ? scan.newestUploaded : undefined);
    } catch (e) {
        Logger.log("Drive copy failed: file=" + report.attachment.getName() + ", messageId=" + report.emailSource.id + ", error=" + e.message);
        notifyDriveCopyFailed(e);
    }
}

function notifyDriveCopyFailed(e) {
    reportFailure(function () {
        notifyDriveProblemOncePerDay("an SEB report is not in Drive yet: `" + e.message + "`. Each run retries e-mails from the last 2 days; " +
            "for older ones run processHistoricalEmails once the cause is fixed");
    });
}

function driveReportsOf(message, emailSource) {
    var source = sourceOf(message);
    if (!source) return [];
    var reports = [];
    message.getAttachments().forEach(function (attachment) {
        var result = getFileConfigAndDate(source, attachment.getName());
        if (result && result.fileConfig.driveKeyword) {
            reports.push({ attachment: attachment, fileConfig: result.fileConfig, reportDate: result.keyStem.replace(/-/g, ""), emailSource: emailSource });
        }
    });
    return everyUsNamedAttachmentAndTheLastPlainOneOfEachReportAsOnS3(reports);
}

function everyUsNamedAttachmentAndTheLastPlainOneOfEachReportAsOnS3(reports) {
    var plainReports = reports.filter(function (report) { return !isUsCopyName(nameWithoutTheSendersVersionSuffix(report.attachment.getName())); });
    return reports.filter(function (report, i) {
        if (isUsCopyName(nameWithoutTheSendersVersionSuffix(report.attachment.getName()))) {
            report.usCopyBesideItsPlainReport = plainReports.some(function (plain) { return isSameReport(plain, report); });
            return true;
        }
        return !reports.slice(i + 1).some(function (later) {
            return !isUsCopyName(nameWithoutTheSendersVersionSuffix(later.attachment.getName())) && isSameReport(later, report);
        });
    });
}

function isSameReport(one, other) {
    return one.fileConfig === other.fileConfig && one.reportDate === other.reportDate;
}

function saveReportToDrive(folder, attachment, fileConfig, reportDate, emailSource, newestUploaded) {
    var name = nameWithoutTheSendersVersionSuffix(attachment.getName());
    if (isUsCopyName(name)) {
        Logger.log("Drive copy skipped, the Sheets scripts would read a _US.csv name as converted: file=" + attachment.getName() + ", messageId=" + emailSource.id);
        alertOnceAboutUsCopyName(attachment.getName(), emailSource, LONE_US_COPY_ADVICE);
        return;
    }
    var s3Key = fileConfig.s3Prefix + formatDateFromCapture(reportDate) + fileConfig.s3Suffix;
    var driveRecord = driveRecordOf(s3Key);
    if (isCompletedDriveCopyFrom(driveRecord, emailSource)) {
        Logger.log("Drive copy skipped, the current copy already comes from this e-mail: file=" + name + ", messageId=" + emailSource.id);
        return;
    }
    if (isReplacedByNewerEmail(s3Key, emailSource, newestUploaded)) {
        Logger.log("Drive copy skipped, the current copy comes from a newer e-mail: file=" + name + ", messageId=" + emailSource.id);
        return;
    }
    recordEmailSource(s3Key, emailSource);

    var family = driveReportFamily(folder, fileConfig, reportDate);
    var currentUsCopies = family.current.filter(function (f) { return isUsCopyName(f.getName()); });
    var currentOriginals = family.current.filter(function (f) { return !isUsCopyName(f.getName()); });

    var content = attachment.getDataAsString();
    var usContent = convertSebCsvToUs(content);
    var currentUsContent = currentUsCopies.length > 0 ? contentOf(currentUsCopies[0]) : null;
    if (currentUsCopies.length === 1 && currentUsContent === usContent && isTheOnlyCurrentFileWith(currentOriginals, content)) {
        Logger.log("Drive copy unchanged, the folder already holds this content: file=" + name + ", messageId=" + emailSource.id);
        recordCompletedDriveCopy(s3Key, emailSource);
        return;
    }
    var takenNames = family.names.slice();
    var plan = driveCopyPlan(driveRecord, emailSource, family, currentUsContent);
    recordDriveCopyStarted(s3Key, emailSource, plan);
    plan.completesVersions.forEach(function (unfinishedVersion) {
        var usContentsOfThatVersion = usContentsOfVersion(family, unfinishedVersion);
        var originalsOfThatVersion = currentOriginals.filter(function (f) {
            return usContentsOfThatVersion.indexOf(convertSebCsvToUs(contentOf(f))) !== -1;
        });
        renameToVersion(originalsOfThatVersion, unfinishedVersion, takenNames);
        currentOriginals = currentOriginals.filter(function (f) { return originalsOfThatVersion.indexOf(f) === -1; });
    });
    var version = plan.version;
    if (currentUsCopies.length === 0) {
        folder.createFile(usCopyName(name), usContent, MimeType.CSV);
    } else {
        updateTheOneCurrentUsCopyInPlace(folder, currentUsCopies, currentUsContent, version, takenNames, usCopyName(name), usContent);
    }
    replaceTheOriginalLastSoFolderReadersSeeTheNewContentFirst(folder, currentOriginals, attachment.copyBlob().setName(name), version, takenNames);
    recordCompletedDriveCopy(s3Key, emailSource);
    Logger.log("Saved to Drive: file=" + name + ", messageId=" + emailSource.id);
}

function updateTheOneCurrentUsCopyInPlace(folder, currentUsCopies, currentUsContent, version, takenNames, usName, usContent) {
    var current = currentUsCopies[0];
    if (currentUsContent !== usContent) {
        keepOldContentAsVersionUnlessAResumedCopyAlreadyDid(folder, current, version, takenNames);
        current.setContent(usContent);
    }
    if (current.getName() !== usName) current.setName(usName);
    currentUsCopies.slice(1).forEach(function (f) { f.setName(freeVersionedName(f.getName(), version, takenNames)); });
}

function keepOldContentAsVersionUnlessAResumedCopyAlreadyDid(folder, current, version, takenNames) {
    var versionName = versionedDriveName(current.getName(), version);
    if (takenNames.indexOf(versionName) !== -1) return;
    current.makeCopy(versionName, folder);
    takenNames.push(versionName);
}

function replaceTheOriginalLastSoFolderReadersSeeTheNewContentFirst(folder, currentOriginals, original, version, takenNames) {
    renameToVersion(currentOriginals, version, takenNames);
    folder.createFile(original);
}

function nameWithoutTheSendersVersionSuffix(attachmentName) {
    return attachmentName.replace(/(_v\d+)+(\.csv)$/i, "$2");
}

function renameToVersion(files, version, takenNames) {
    files.forEach(function (f) { f.setName(freeVersionedName(f.getName(), version, takenNames)); });
}

function freeVersionedName(name, version, takenNames) {
    var free = version;
    while (takenNames.indexOf(versionedDriveName(name, free)) !== -1) free++;
    takenNames.push(versionedDriveName(name, free));
    return versionedDriveName(name, free);
}

var DRIVE_SOURCE_PROPERTY_PREFIX = "drive_source:";

function driveRecordOf(s3Key) {
    return parseEmailSource(s3Key, PropertiesService.getScriptProperties().getProperty(DRIVE_SOURCE_PROPERTY_PREFIX + s3Key));
}

function isCompletedDriveCopyFrom(driveRecord, emailSource) {
    return Boolean(driveRecord) && driveRecord.id === emailSource.id && !driveRecord.unfinishedVersion;
}

function driveCopyPlan(driveRecord, emailSource, family, currentUsContent) {
    var unfinished = Boolean(driveRecord) && Boolean(driveRecord.unfinishedVersion);
    if (!unfinished) return { version: family.nextVersion, completesVersions: [] };
    var stillToComplete = driveRecord.completesVersions || [];
    if (driveRecord.id === emailSource.id) return { version: driveRecord.unfinishedVersion, completesVersions: stillToComplete };
    var otherEmailsUsContents = usContentsOfVersion(family, driveRecord.unfinishedVersion);
    if (otherEmailsUsContents.length === 0) return { version: family.nextVersion, completesVersions: stillToComplete };
    if (otherEmailsUsContents.indexOf(currentUsContent) !== -1) return { version: driveRecord.unfinishedVersion, completesVersions: stillToComplete };
    return { version: family.nextVersion, completesVersions: stillToComplete.concat([driveRecord.unfinishedVersion]) };
}

function usContentsOfVersion(family, version) {
    return family.versioned.filter(function (f) { return isUsCopyVersionName(f.getName(), version); }).map(contentOf);
}

function isUsCopyVersionName(name, version) {
    return new RegExp("_us_v" + version + "\\.csv$", "i").test(name);
}

function recordDriveCopyStarted(s3Key, emailSource, plan) {
    var started = { date: emailSource.date, id: emailSource.id, unfinishedVersion: plan.version };
    if (plan.completesVersions.length > 0) started.completesVersions = plan.completesVersions;
    PropertiesService.getScriptProperties().setProperty(DRIVE_SOURCE_PROPERTY_PREFIX + s3Key, JSON.stringify(started));
}

function recordCompletedDriveCopy(s3Key, emailSource) {
    try {
        PropertiesService.getScriptProperties().setProperty(DRIVE_SOURCE_PROPERTY_PREFIX + s3Key, JSON.stringify(emailSource));
    } catch (e) {
        Logger.log("Drive record not saved, the copy itself went through: key=" + s3Key + ", error=" + e.message);
    }
}

var US_NAME_ALERT_PROPERTY_PREFIX = "us_name_alerted:";
var LONE_US_COPY_ADVICE = "Resend it without the _US ending";
var US_COPY_BESIDE_ITS_PLAIN_REPORT_ADVICE = "The same e-mail has the report without the _US ending, and that one was used: nothing to resend";

function alertOnceAboutUsCopyName(name, emailSource, advice) {
    var key = US_NAME_ALERT_PROPERTY_PREFIX + emailSource.id + ":" + simpleHash(name);
    try {
        var props = PropertiesService.getScriptProperties();
        if (props.getProperty(key)) return;
        var delivered = notifyDriveProblemOncePerDay("`" + name + "` from the e-mail of " + emailSource.date + " (Gmail id " + emailSource.id + ") was not saved to Drive: its name ends in _US.csv, " +
            "which the Google Sheets scripts would read unconverted. " + advice);
        if (delivered) props.setProperty(key, JSON.stringify(emailSource));
    } catch (e) {
        Logger.log("Record of the _US.csv alert not saved: key=" + key + ", error=" + e.message);
    }
}

function isTheOnlyCurrentFileWith(files, content) {
    return files.length === 1 && contentOf(files[0]) === content;
}

function contentOf(file) {
    return file.getBlob().getDataAsString();
}

function isOlderThanCurrentSource(source, current) {
    if (!current || current.id === source.id) return false;
    var sourceTime = new Date(source.date).getTime();
    var currentTime = new Date(current.date).getTime();
    return sourceTime < currentTime || (sourceTime === currentTime && source.id < current.id);
}

function forgetOldRecords(props, now) {
    var oldest = now.getTime() - RECORD_KEEP_DAYS * DAY_MILLIS;
    var all = props.getProperties();
    Object.keys(all).forEach(function (key) {
        var readTime = recordTimeReaderFor(key);
        if (readTime && readTime(all[key]) < oldest) props.deleteProperty(key);
    });
}

function recordTimeReaderFor(key) {
    var record = RECORD_TIME_READERS.find(function (candidate) { return key.indexOf(candidate.prefix) === 0; });
    return record ? record.readTime : null;
}

function sourceTime(record) {
    try {
        return new Date(JSON.parse(record).date).getTime() || 0;
    } catch (e) {
        return 0;
    }
}

var RECORD_TIME_READERS = [
    { prefix: REPORT_SOURCE_PROPERTY_PREFIX, readTime: sourceTime },
    { prefix: DRIVE_SOURCE_PROPERTY_PREFIX, readTime: sourceTime },
    { prefix: US_NAME_ALERT_PROPERTY_PREFIX, readTime: sourceTime },
    { prefix: SKIPPED_NOTIFIED_PROPERTY_PREFIX, readTime: alertTime },
    { prefix: ORDER_EMAIL_COPY_PROPERTY_PREFIX, readTime: sourceTime },
];

function alertTime(record) {
    return new Date(record).getTime() || 0;
}

function driveReportFamily(folder, fileConfig, reportDate) {
    var current = [];
    var versioned = [];
    var names = [];
    var files = folder.getFiles();
    while (files.hasNext()) {
        var file = files.next();
        var name = file.getName();
        if (!isSameDriveReport(name, fileConfig, reportDate)) continue;
        names.push(name);
        if (isVersionedDriveName(name)) versioned.push(file);
        else current.push(file);
    }
    return { current: current, versioned: versioned, names: names, nextVersion: nextDriveVersion(names) };
}

function isSameDriveReport(name, fileConfig, reportDate) {
    var match = name.match(fileConfig.pattern);
    return !!match && match[1] === reportDate;
}

function isVersionedDriveName(name) {
    return /_v\d+\.csv$/i.test(name);
}

function nextDriveVersion(names) {
    var next = 1;
    names.forEach(function (name) {
        var version = name.match(/_v(\d+)\.csv$/i);
        if (version) next = Math.max(next, parseInt(version[1], 10) + 1);
    });
    return next;
}

function versionedDriveName(name, version) {
    return name.replace(/\.csv$/i, "") + "_v" + version + ".csv";
}

function usCopyName(name) {
    return name.replace(/\.csv$/i, "") + "_US.csv";
}

function isUsCopyName(name) {
    return /_us\.csv$/i.test(name);
}

function convertSebCsvToUs(content) {
    return content.replace(/,/g, ".").replace(/;/g, ",");
}

function alertsSentToday(stored, today) {
    try {
        var alerted = JSON.parse(stored);
        if (alerted && alerted.day === today && Array.isArray(alerted.problems)) return alerted;
    } catch (e) {
        Logger.log("Drive alert record unreadable, starting a new one: error=" + e.message);
    }
    return { day: today, problems: [] };
}

function notifyDriveProblemOncePerDay(problem) {
    return notifyOncePerDay(DRIVE_ALERTS_PROPERTY, problem,
        ":warning: " + problem + ". The Google Sheets NAV fallback reads the Drive folder.");
}

function notifyOncePerDay(alertsProperty, problem, text) {
    try {
        var today = Utilities.formatDate(new Date(), "Europe/Tallinn", "yyyy-MM-dd");
        var props = PropertiesService.getScriptProperties();
        var alerted = alertsSentToday(props.getProperty(alertsProperty), today);
        var key = simpleHash(problem);
        if (alerted.problems.indexOf(key) !== -1) return true;
        if (!notifySlack(text)) return false;
        alerted.problems.push(key);
        props.setProperty(alertsProperty, JSON.stringify(alerted));
        return true;
    } catch (e) {
        Logger.log("Alert failed: property=" + alertsProperty + ", error=" + e.message + ", problem=" + problem);
        return false;
    }
}

var FUNDS_MAILBOX = "funds@tuleva.ee";

function sourceOf(message) {
    var sender = message.getFrom();
    var sentByFundsMailbox = addressOf(sender) === FUNDS_MAILBOX && wasSentByFundsMailbox(message);
    return getSourceForMessage(sender, recipientsOf(message), sentByFundsMailbox);
}

function wasSentByFundsMailbox(message) {
    var messageId = (message.getHeader("Message-ID") || "").replace(/^<|>$/g, "");
    return messageId !== "" && GmailApp.search("in:sent rfc822msgid:" + messageId).length > 0;
}

function getSourceForMessage(sender, recipients, sentByFundsMailbox) {
    if (addressOf(sender) === FUNDS_MAILBOX) {
        return isCorrectionTheFundsMailboxSentItself(recipients, sentByFundsMailbox) ? SOURCES.SEB : null;
    }
    return getSourceForSender(sender);
}

function isCorrectionTheFundsMailboxSentItself(recipients, sentByFundsMailbox) {
    return sentByFundsMailbox && isAddressedOnlyTo(recipients, FUNDS_MAILBOX);
}

function recipientsOf(message) {
    return [message.getTo(), message.getCc(), message.getBcc()].join(", ");
}

function addressOf(mailbox) {
    var bracketed = mailbox.match(/<([^>]*)>\s*$/);
    return (bracketed ? bracketed[1] : mailbox).trim().toLowerCase();
}

function isAddressedOnlyTo(recipients, address) {
    var addresses = recipients.match(/[^\s<>,;"]+@[^\s<>,;"]+/g) || [];
    return addresses.length > 0 && addresses.every(function (a) { return a.toLowerCase() === address; });
}

function getSourceForSender(sender) {
    var address = addressOf(sender);
    for (var key in SOURCES) {
        var senders = SOURCES[key].senders;
        for (var i = 0; i < senders.length; i++) {
            if (senders[i].toLowerCase() === address) {
                return SOURCES[key];
            }
        }
    }
    return null;
}

function getFileConfigAndDate(source, filename) {
    for (var i = 0; i < source.files.length; i++) {
        var fileConfig = source.files[i];
        var match = filename.match(fileConfig.pattern);
        if (match && match[1]) {
            var keyStem = fileConfig.keyFromCapture ? match[1] : formatDateFromCapture(match[1]);
            return { fileConfig: fileConfig, keyStem: keyStem };
        }
    }
    return null;
}

function s3KeyFor(result, emailSource) {
    var stem = result.fileConfig.keyPerEmail ? result.keyStem + "_" + emailSource.id : result.keyStem;
    return result.fileConfig.s3Prefix + stem + result.fileConfig.s3Suffix;
}

function formatDateFromCapture(ymd) {
    return ymd.substring(0, 4) + "-" + ymd.substring(4, 6) + "-" + ymd.substring(6, 8);
}

function isBinaryFileConfig(fileConfig) {
    return !!fileConfig.binary;
}

function resolveContentType(fileConfig) {
    return fileConfig.contentType || "text/csv";
}

function incrementUploadLabel(thread) {
    var currentCount = getUploadCount(thread);
    var newCount = currentCount + 1;
    var newLabelName = formatUploadLabelName(newCount);

    if (currentCount > 0) {
        var oldLabel = GmailApp.getUserLabelByName(formatUploadLabelName(currentCount));
        if (oldLabel) {
            thread.removeLabel(oldLabel);
        }
    }

    var newLabel = getOrCreateLabel(newLabelName);
    thread.addLabel(newLabel);
    Logger.log("Labeled thread: " + newLabelName);
}

function getUploadCount(thread) {
    var labelNames = thread.getLabels().map(function (l) { return l.getName(); });
    return parseUploadCountFromLabelNames(labelNames);
}

function getOrCreateLabel(labelName) {
    var label = GmailApp.getUserLabelByName(labelName);
    if (!label) {
        label = GmailApp.createLabel(labelName);
    }
    return label;
}

function uploadToS3(bucket, key, content, contentType) {
    var props = PropertiesService.getScriptProperties();
    var accessKey = props.getProperty("AWS_ACCESS_KEY_ID");
    var secretKey = props.getProperty("AWS_SECRET_ACCESS_KEY");
    var region = props.getProperty("AWS_REGION") || "eu-central-1";

    if (!accessKey || !secretKey) {
        throw new Error("AWS credentials not configured in Script Properties");
    }

    var host = bucket + ".s3." + region + ".amazonaws.com";
    var url = "https://" + host + "/" + key;

    var now = new Date();
    var amzDate = formatAmzDate(now);
    var dateStamp = amzDate.substring(0, 8);

    var contentBytes = Utilities.newBlob(content).getBytes();
    var payloadHash = sha256Hex(contentBytes);

    var headers = {
        "Content-Type": contentType,
        "x-amz-content-sha256": payloadHash,
        "x-amz-date": amzDate
    };

    var signedHeaders = "content-type;host;x-amz-content-sha256;x-amz-date";
    var canonicalHeaders =
        "content-type:" + contentType + "\n" +
        "host:" + host + "\n" +
        "x-amz-content-sha256:" + payloadHash + "\n" +
        "x-amz-date:" + amzDate + "\n";

    var canonicalRequest =
        "PUT\n" +
        "/" + key + "\n" +
        "\n" +
        canonicalHeaders + "\n" +
        signedHeaders + "\n" +
        payloadHash;

    var algorithm = "AWS4-HMAC-SHA256";
    var credentialScope = dateStamp + "/" + region + "/s3/aws4_request";
    var stringToSign =
        algorithm + "\n" +
        amzDate + "\n" +
        credentialScope + "\n" +
        sha256Hex(Utilities.newBlob(canonicalRequest).getBytes());

    var signingKey = getSignatureKey(secretKey, dateStamp, region, "s3");
    var signature = hmacSha256Hex(signingKey, stringToSign);

    var authorizationHeader =
        algorithm + " " +
        "Credential=" + accessKey + "/" + credentialScope + ", " +
        "SignedHeaders=" + signedHeaders + ", " +
        "Signature=" + signature;

    headers["Authorization"] = authorizationHeader;

    var options = {
        "method": "PUT",
        "headers": headers,
        "payload": contentBytes,
        "muteHttpExceptions": true
    };

    var response = UrlFetchApp.fetch(url, options);
    var responseCode = response.getResponseCode();

    if (responseCode !== 200) {
        throw new Error("S3 upload failed: " + responseCode + " - " + response.getContentText());
    }

    return response;
}

function formatAmzDate(date) {
    return Utilities.formatDate(date, "UTC", "yyyyMMdd'T'HHmmss'Z'");
}

function sha256Hex(data) {
    var hash = Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, data);
    return bytesToHex(hash);
}

function hmacSha256(key, data) {
    var dataBytes = (typeof data === 'string') ? Utilities.newBlob(data).getBytes() : data;
    var keyBytes = (typeof key === 'string') ? Utilities.newBlob(key).getBytes() : key;
    return Utilities.computeHmacSignature(Utilities.MacAlgorithm.HMAC_SHA_256, dataBytes, keyBytes);
}

function hmacSha256Hex(key, data) {
    var signature = hmacSha256(key, data);
    return bytesToHex(signature);
}

function getSignatureKey(key, dateStamp, region, service) {
    var kDate = hmacSha256("AWS4" + key, dateStamp);
    var kRegion = hmacSha256(kDate, region);
    var kService = hmacSha256(kRegion, service);
    var kSigning = hmacSha256(kService, "aws4_request");
    return kSigning;
}

function bytesToHex(bytes) {
    return bytes.map(function(byte) {
        return ("0" + (byte & 0xFF).toString(16)).slice(-2);
    }).join("");
}

function testUpload() {
    var testContent = "ReportDate;NAVDate;Portfolio\n06.01.2026;05.01.2026;Test";

    uploadToS3(S3_BUCKET, "seb/test_positions.csv", testContent, "text/csv");
    Logger.log("Test upload successful: s3://" + S3_BUCKET + "/seb/test_positions.csv");

    uploadToS3(S3_BUCKET, "seb/test_pending_transactions.csv", testContent, "text/csv");
    Logger.log("Test upload successful: s3://" + S3_BUCKET + "/seb/test_pending_transactions.csv");

    Logger.log("All test uploads successful!");
}

function dryRun() {
    var searchQuery = gmailSearchQuery(7);
    Logger.log("DRY RUN - Searching with query: " + searchQuery);

    var threads = GmailApp.search(searchQuery);
    Logger.log("Found " + threads.length + " email threads");

    for (var i = 0; i < threads.length; i++) {
        dryRunThread(threads[i]);
    }

    Logger.log("DRY RUN complete");
}

function dryRunThread(thread) {
    var currentLabel = getUploadCount(thread);
    Logger.log("Thread: " + thread.getFirstMessageSubject() + " (current label: " + currentLabel + "x)");

    var messages = thread.getMessages();
    for (var j = 0; j < messages.length; j++) {
        var message = messages[j];
        var sender = message.getFrom();
        var source = sourceOf(message);

        Logger.log("  Message from: " + sender + " at " + message.getDate());

        if (!source) {
            Logger.log("    -> Would SKIP (not from known sender)");
            continue;
        }

        var attachments = message.getAttachments();
        var keysWithAPlainAttachment = keysOfAttachmentsWithoutUsEnding(source, attachments, emailSourceOf(message));
        for (var k = 0; k < attachments.length; k++) {
            var filename = attachments[k].getName();
            var result = getFileConfigAndDate(source, filename);
            if (result) {
                var s3Key = s3KeyFor(result, emailSourceOf(message));
                if (isSebUsCopyBesideItsPlainReport(result.fileConfig, filename, s3Key, keysWithAPlainAttachment)) {
                    Logger.log("    -> Would SKIP: " + filename + ", the e-mail also has the report without the _US ending");
                    continue;
                }
                Logger.log("    -> Would UPLOAD: " + filename + " to s3://" + S3_BUCKET + "/" + s3Key);
            } else {
                Logger.log("    -> Would SKIP: Unknown file pattern: " + filename);
            }
        }
    }
}

function removeAllUploadLabels() {
    for (var count = 1; count <= 10; count++) {
        var labelName = formatUploadLabelName(count);
        var label = GmailApp.getUserLabelByName(labelName);
        if (label) {
            var threads = label.getThreads();
            Logger.log("Removing label " + labelName + " from " + threads.length + " threads");
            for (var i = 0; i < threads.length; i++) {
                threads[i].removeLabel(label);
            }
        }
    }
    Logger.log("All upload labels removed");
}

// Node.js compatibility shim — invisible to the Apps Script V8 runtime; lets Jest
// require this file for unit tests with no build step.
if (typeof module !== "undefined" && module.exports) {
    module.exports = {
        SOURCES,
        getSourceForSender,
        getSourceForMessage,
        getFileConfigAndDate,
        s3KeyFor,
        isMessageWithinWindow,
        shouldProcessMessage,
        parseUploadCountFromLabelNames,
        formatUploadLabelName,
        partitionFilenamesByMatch,
        shouldAlertOnUnmatched,
        shouldNotifyAboutSkipped,
        dedupKeyFor,
        formatUnmatchedAttachmentAlert,
        isIgnoredFilename,
        isBinaryFileConfig,
        resolveContentType,
        notifySlack,
        processNewEmails,
        processHistoricalEmails,
        dryRun,
        uploadMatchingAttachments,
        saveReportsToDrive,
        saveThreadToDrive,
        saveReportToDrive,
        isOlderThanCurrentSource,
        forgetOldRecords,
        driveReportFamily,
        isSameDriveReport,
        isVersionedDriveName,
        nextDriveVersion,
        versionedDriveName,
        usCopyName,
        isUsCopyName,
        convertSebCsvToUs,
        notifyDriveProblemOncePerDay,
        gmailSearchQuery,
        daysToReach,
        messagesFrom,
        backfillQueue,
        backfillTimeIsUp,
        backfillRequested,
        requestBackfill,
        finishBackfill,
        orderEmailCopyQuery,
        orderFileOf,
        csvOrderRows,
        xlsxOrderRows,
        hasUnsubscribeLink,
        addressesIn,
    };
}
