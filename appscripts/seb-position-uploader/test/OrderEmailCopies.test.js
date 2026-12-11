const crypto = require("crypto");
const {
  SOURCES,
  processNewEmails,
  processHistoricalEmails,
  orderEmailCopyQuery,
  orderFileOf,
  csvOrderRows,
  xlsxOrderRows,
  hasUnsubscribeLink,
  addressesIn,
  forgetOldRecords,
} = require("../src/Code");

const SENT_AT = new Date("2026-12-02T10:58:00Z");
const GMAIL_ID = "18f0c00000000001";

function signedBytes(text) {
  return Array.from(Buffer.from(text, "utf8"), (b) => (b > 127 ? b - 256 : b));
}

function sha256Of(text) {
  return crypto.createHash("sha256").update(Buffer.from(text, "utf8")).digest("hex");
}

function zipEntry(name, xml) {
  return { getName: () => name, getDataAsString: () => xml };
}

function attachment(name, content, { zipEntries, inline = false } = {}) {
  return {
    inline,
    getName: () => name,
    getBytes: () => signedBytes(content),
    getDataAsString: () => content,
    copyBlob: () => {
      const blob = { zipEntries, contentType: null };
      blob.setContentType = (type) => {
        blob.contentType = type;
        return blob;
      };
      return blob;
    },
  };
}

const SEB_FUND_CSV = [
  ";ORDER;;;;;;;;;;;;;",
  ";Fund units;;;;;;;;;;;;;",
  "Original reference;Client name;Securities Acc ;Cash Acc;Currency;Transaction Type;Trade Date;Settlement Date;Security Name;ISIN;Quantity;Price;Transaction Sum;Transaction fee;Total Sum",
  "uuid-1;Fund A;ACC-1;CASH-1;EUR;SUBS;;;Index fund;EE0000000001;;;1000.00;;",
  "uuid-2;Fund B;ACC-2;CASH-2;EUR;REDM;;;Index fund;EE0000000002;12.5;;;;",
].join("\n");

const SHARED_STRINGS =
  '<?xml version="1.0"?><sst count="5" uniqueCount="5">' +
  "<si><t>Symbol</t></si><si><t>ISIN</t></si><si><t>IE00TEST0001</t></si><si/>" +
  '<si><r><t>Approximate total </t></r><r><t xml:space="preserve">order size:</t></r></si></sst>';

const FT_SHEET =
  '<?xml version="1.0"?><worksheet><sheetData>' +
  '<row r="1"><c r="A1" t="s"><v>0</v></c><c r="G1" t="s"><v>1</v></c></row>' +
  '<row r="2"><c r="A2" t="inlineStr"><is><t>SYM1</t></is></c><c r="G2" t="s"><v>2</v></c><c r="H2"><v>1000.5</v></c></row>' +
  '<row r="3"><c r="A3" t="inlineStr"><is><t>SYM2</t></is></c><c r="G3" t="inlineStr"><is><t>IE00TEST0002</t></is></c></row>' +
  '<row r="4"><c r="G4" t="s"><v>4</v></c><c r="H4"><v>2000.5</v></c></row>' +
  '<row r="5"/>' +
  "</sheetData></worksheet>";

function ftFile(name = "FT_ETF_orders_02122026.xlsx") {
  return attachment(name, "ft-xlsx-bytes", {
    zipEntries: [zipEntry("xl/sharedStrings.xml", SHARED_STRINGS), zipEntry("xl/worksheets/sheet1.xml", FT_SHEET)],
  });
}

function orderEmail({
  id = GMAIL_ID,
  date = SENT_AT,
  from = "Staff One <staff1@tuleva.ee>",
  to = "Desk <orders@desk.example>",
  cc = '"Funds" <funds@tuleva.ee>, staff2@tuleva.ee',
  subject = "Tuleva ETF orders 02.12.2026 – MOC",
  attachments = [ftFile()],
  headers = {},
  body = "<p>Please confirm!</p>",
  unreadable = false,
} = {}) {
  return {
    getId: () => id,
    getDate: () => date,
    getFrom: () => from,
    getTo: () => to,
    getCc: () => cc,
    getBcc: () => "",
    getSubject: () => subject,
    getHeader: (name) => headers[name] || "",
    getBody: () => body,
    getAttachments: (options) => {
      if (unreadable) throw new Error("Gmail is unavailable");
      return options && options.includeInlineImages === false ? attachments.filter((a) => !a.inline) : attachments;
    },
  };
}

function thread(messages, id = "thread-1") {
  return { getId: () => id, getMessages: () => messages, getLabels: () => [] };
}

function installFakes({ threads = [], properties = {}, failingS3Prefixes = [] } = {}) {
  const props = Object.assign({ AWS_ACCESS_KEY_ID: "test-key", AWS_SECRET_ACCESS_KEY: "test-secret" }, properties);
  const logs = [];
  const queries = [];
  const s3 = {};
  const slack = [];
  const unzipped = [];
  global.Logger = { log: (line) => logs.push(String(line)) };
  global.MimeType = { CSV: "text/csv" };
  global.Utilities = {
    formatDate: () => "2026-12-02",
    newBlob: (content) => ({ getBytes: () => (Array.isArray(content) ? content : signedBytes(String(content))) }),
    computeDigest: (algorithm, bytes) =>
      Array.from(crypto.createHash("sha256").update(Buffer.from(bytes.map((b) => b & 0xff))).digest(), (b) => (b > 127 ? b - 256 : b)),
    computeHmacSignature: () => [4, 5, 6],
    unzip: (blob) => {
      unzipped.push(blob.contentType);
      if (!blob.zipEntries) throw new Error("Invalid argument: blob");
      return blob.zipEntries;
    },
    DigestAlgorithm: { SHA_256: "SHA_256" },
    MacAlgorithm: { HMAC_SHA_256: "HMAC_SHA_256" },
  };
  global.PropertiesService = {
    getScriptProperties: () => ({
      getProperty: (key) => (key in props ? props[key] : null),
      setProperty: (key, value) => {
        props[key] = value;
      },
      getProperties: () => Object.assign({}, props),
      deleteProperty: (key) => {
        delete props[key];
      },
    }),
  };
  global.LockService = { getScriptLock: () => ({ tryLock: () => true, releaseLock: () => {} }) };
  global.DriveApp = { getFolderById: () => ({ getFiles: () => ({ hasNext: () => false }) }) };
  global.GmailApp = {
    search: (query) => {
      queries.push(query);
      return typeof threads === "function" ? threads(query) : threads;
    },
    getUserLabelByName: (name) => ({ getName: () => name }),
  };
  global.UrlFetchApp = {
    fetch(url, options) {
      if (url.includes(".amazonaws.com/")) {
        const key = url.split(".amazonaws.com/")[1];
        if (failingS3Prefixes.some((prefix) => key.startsWith(prefix))) {
          return { getResponseCode: () => 403, getContentText: () => "AccessDenied" };
        }
        s3[key] = { body: Buffer.from(options.payload.map((b) => b & 0xff)).toString("utf8"), contentType: options.headers["Content-Type"] };
        return { getResponseCode: () => 200, getContentText: () => "ok" };
      }
      slack.push(JSON.parse(options.payload).text);
      return { getResponseCode: () => 200, getContentText: () => "ok" };
    },
  };
  return { props, logs, queries, s3, slack, unzipped };
}

beforeEach(() => {
  jest.useFakeTimers({ now: new Date("2026-12-02T11:00:00Z") });
});

afterEach(() => {
  jest.useRealTimers();
  ["Logger", "MimeType", "Utilities", "PropertiesService", "LockService", "DriveApp", "GmailApp", "UrlFetchApp"].forEach(
    (name) => delete global[name],
  );
});

describe("uploading the funds@ copies of trade order e-mails", () => {
  test("a run uploads one JSON record per order e-mail copy, keyed by its Gmail id", () => {
    const fakes = installFakes({ threads: [thread([orderEmail()])] });

    processNewEmails();

    expect(Object.keys(fakes.s3)).toEqual(["order-email-copies/" + GMAIL_ID + ".json"]);
    expect(fakes.s3["order-email-copies/" + GMAIL_ID + ".json"].contentType).toBe("application/json");
    expect(JSON.parse(fakes.s3["order-email-copies/" + GMAIL_ID + ".json"].body)).toEqual({
      gmailId: GMAIL_ID,
      sentAt: "2026-12-02T10:58:00.000Z",
      from: "staff1@tuleva.ee",
      to: ["orders@desk.example"],
      cc: ["funds@tuleva.ee", "staff2@tuleva.ee"],
      subject: "Tuleva ETF orders 02.12.2026 – MOC",
      attachments: [{ name: "FT_ETF_orders_02122026.xlsx", sha256: sha256Of("ft-xlsx-bytes"), orderRows: 2 }],
      listUnsubscribe: false,
      unsubscribeLink: false,
    });
  });

  test("the copies are searched for wherever funds@ is a recipient, in the run's own window", () => {
    expect(orderEmailCopyQuery(2)).toBe("{to:funds@tuleva.ee cc:funds@tuleva.ee} has:attachment newer_than:2d");

    const fakes = installFakes();
    processHistoricalEmails();

    expect(fakes.queries).toContain(orderEmailCopyQuery(7));
  });

  test("each SEB fund order file row and each FT and SEB ETF order line is counted, and every regular attachment is listed", () => {
    const fakes = installFakes({
      threads: [
        thread([
          orderEmail({
            attachments: [
              attachment("SEB_FUND_ORDERS_02122026_2.csv", SEB_FUND_CSV),
              attachment("notes.txt", "plain"),
              attachment("logo.png", "png", { inline: true }),
            ],
          }),
        ]),
      ],
    });

    processNewEmails();

    expect(JSON.parse(fakes.s3["order-email-copies/" + GMAIL_ID + ".json"].body).attachments).toEqual([
      { name: "SEB_FUND_ORDERS_02122026_2.csv", sha256: sha256Of(SEB_FUND_CSV), orderRows: 2 },
      { name: "notes.txt", sha256: sha256Of("plain"), orderRows: null },
    ]);
  });

  test("an order workbook that cannot be read is listed with its hash and no row count, and the copy is still uploaded", () => {
    const fakes = installFakes({ threads: [thread([orderEmail({ attachments: [attachment("SEB_ETF_tehingud_02122026.xlsx", "not-a-zip")] })])] });

    processNewEmails();

    expect(JSON.parse(fakes.s3["order-email-copies/" + GMAIL_ID + ".json"].body).attachments).toEqual([
      { name: "SEB_ETF_tehingud_02122026.xlsx", sha256: sha256Of("not-a-zip"), orderRows: null },
    ]);
    expect(fakes.unzipped).toEqual(["application/zip"]);
  });

  test("an e-mail with order files from outside tuleva.ee, or from tuleva.ee without an order file, is not a copy", () => {
    const fakes = installFakes({
      threads: [
        thread([
          orderEmail({ id: "from-desk", from: "Desk <orders@desk.example>" }),
          orderEmail({ id: "uuid-workbook", attachments: [attachment("Tehingud_UUID_20261202_1058.xlsx", "x")] }),
          orderEmail({ id: "inline-only", attachments: [attachment("FT_ETF_orders_02122026.xlsx", "x", { inline: true })] }),
        ]),
      ],
    });

    processNewEmails();

    expect(fakes.s3).toEqual({});
  });

  test("a copy uploaded once is not uploaded again by the next run", () => {
    const fakes = installFakes({ threads: [thread([orderEmail()])] });
    processNewEmails();
    delete fakes.s3["order-email-copies/" + GMAIL_ID + ".json"];

    processNewEmails();

    expect(fakes.s3).toEqual({});
    expect(JSON.parse(fakes.props["order_email_copy:" + GMAIL_ID])).toEqual({ date: "2026-12-02T10:58:00.000Z", id: GMAIL_ID });
  });

  test("the record of an uploaded copy is dropped once its e-mail is more than 45 days old", () => {
    const fakes = installFakes({
      properties: {
        "order_email_copy:old": JSON.stringify({ date: "2026-10-17T10:00:00.000Z", id: "old" }),
        "order_email_copy:recent": JSON.stringify({ date: "2026-10-19T10:00:00.000Z", id: "recent" }),
      },
    });

    forgetOldRecords(PropertiesService.getScriptProperties(), new Date("2026-12-02T11:00:00Z"));

    expect(Object.keys(fakes.props).filter((key) => key.startsWith("order_email_copy:"))).toEqual(["order_email_copy:recent"]);
  });

  test("a copy S3 rejects is retried by every run, Slack hears from the third failed run on, once a day, and the run does not fail", () => {
    const fakes = installFakes({
      threads: [thread([orderEmail()])],
      properties: { SLACK_WEBHOOK_URL: "https://hooks.example/x" },
      failingS3Prefixes: ["order-email-copies/"],
    });

    const orderCopyAlerts = () => fakes.slack.filter((text) => text.includes("order e-mail copy"));
    processNewEmails();
    processNewEmails();
    expect(orderCopyAlerts()).toEqual([]);
    processNewEmails();
    processNewEmails();

    expect(fakes.props["order_email_copy:" + GMAIL_ID]).toBeUndefined();
    expect(orderCopyAlerts()).toHaveLength(1);
  });

  test("a report upload that fails does not keep the copies from S3", () => {
    const sebReport = {
      getId: () => "seb-1",
      getDate: () => SENT_AT,
      getFrom: () => "SEB <" + SOURCES.SEB.senders[0] + ">",
      getTo: () => "funds@tuleva.ee",
      getCc: () => "",
      getBcc: () => "",
      getAttachments: () => [attachment("TULEVA_pos_raport_20261202.csv", "A;1\n")],
    };
    const fakes = installFakes({ threads: [thread([sebReport, orderEmail()])], failingS3Prefixes: ["seb/"] });

    expect(() => processNewEmails()).toThrow("S3 upload failed: 403");

    expect(Object.keys(fakes.s3)).toEqual(["order-email-copies/" + GMAIL_ID + ".json"]);
  });

  test("a message that cannot be read does not keep the other copies from S3", () => {
    const fakes = installFakes({
      threads: (query) => (query.startsWith("{") ? [thread([orderEmail({ id: "broken", unreadable: true }), orderEmail()])] : []),
    });

    processNewEmails();

    expect(Object.keys(fakes.s3)).toEqual(["order-email-copies/" + GMAIL_ID + ".json"]);
    expect(fakes.logs).toContainEqual(expect.stringContaining("Order e-mail copy not uploaded: messageId=broken"));
  });
});

describe("recognising an order e-mail", () => {
  test.each([
    ["FT_ETF_orders_02122026.xlsx"],
    ["FT_ETF_orders_02122026_2.xlsx"],
    ["SEB_ETF_tehingud_02122026.xlsx"],
    ["SEB_ETF_tehingud_02122026_3.xlsx"],
    ["SEB_FUND_ORDERS_02122026.csv"],
    ["seb_fund_orders_02122026_2.CSV"],
  ])("%s is an order file", (name) => {
    expect(orderFileOf(name)).not.toBeNull();
  });

  test.each([
    ["FT_ETF_orders_02122026.csv"],
    ["SEB_FUND_ORDERS_02122026.xlsx"],
    ["FT_ETF_orders_2122026.xlsx"],
    ["FT_TUK75_ETF_orders_2026-12-02T10:58:00Z.xlsx"],
    ["Tehingud_UUID_20261202_1058.xlsx"],
    ["copy of FT_ETF_orders_02122026.xlsx"],
  ])("%s is not an order file", (name) => {
    expect(orderFileOf(name)).toBeNull();
  });
});

describe("order rows", () => {
  test("a CSV row counts when it carries an ISIN, so the preamble and header rows do not", () => {
    expect(csvOrderRows(SEB_FUND_CSV)).toBe(2);
    expect(csvOrderRows(SEB_FUND_CSV.replace(/\n/g, "\r\n") + "\r\n")).toBe(2);
  });

  test("a worksheet row counts when a shared or inline string cell is an ISIN, so the header and total rows do not", () => {
    expect(xlsxOrderRows([zipEntry("xl/sharedStrings.xml", SHARED_STRINGS), zipEntry("xl/worksheets/sheet1.xml", FT_SHEET)])).toBe(2);
  });

  test("a workbook without shared strings is read from its inline strings", () => {
    const sheet = '<worksheet><sheetData><row r="1"><c t="inlineStr"><is><t>IE00TEST0003</t></is></c></row></sheetData></worksheet>';
    expect(xlsxOrderRows([zipEntry("xl/worksheets/sheet1.xml", sheet)])).toBe(1);
  });

  test("a workbook without a first worksheet has no row count", () => {
    expect(xlsxOrderRows([zipEntry("xl/sharedStrings.xml", SHARED_STRINGS)])).toBeNull();
  });
});

describe("unsubscribe evidence", () => {
  test("a List-Unsubscribe header is recorded", () => {
    const fakes = installFakes({
      threads: [thread([orderEmail({ headers: { "List-Unsubscribe": "<mailto:unsub@mail.example>" } })])],
    });

    processNewEmails();

    const record = JSON.parse(fakes.s3["order-email-copies/" + GMAIL_ID + ".json"].body);
    expect([record.listUnsubscribe, record.unsubscribeLink]).toEqual([true, false]);
  });

  test.each([
    ['<p>Orders</p><a href="https://mail.example/track/unsub.php?u=1">unsubscribe from this list</a>'],
    ['<a href="https://mail.example/x">Unsubscribe</a>'],
    ["Orders\nunsubscribe from this list: https://mail.example/track/unsub.php?u=1"],
  ])("a body with an unsubscribe link: %s", (body) => {
    expect(hasUnsubscribeLink(body)).toBe(true);
  });

  test.each([["<p>Please confirm!</p>"], ['<a href="https://tuleva.example/orders">orders</a>']])("a body without one: %s", (body) => {
    expect(hasUnsubscribeLink(body)).toBe(false);
  });
});

describe("addressesIn", () => {
  test("keeps the lower-cased addresses of a header, without display names", () => {
    expect(addressesIn('"Desk, Orders" <Orders@Desk.example>, other@desk.example')).toEqual(["orders@desk.example", "other@desk.example"]);
    expect(addressesIn("")).toEqual([]);
  });
});
