package ee.tuleva.onboarding.investment;

public final class JobRunSchedule {

  private JobRunSchedule() {}

  public static final String TIMEZONE = "Europe/Tallinn";

  public static final String IMPORT_BUSINESS_HOURS = "0 */5 8-17 * * *";

  public static final String TRANSACTION_COMMAND = "0 * * * * *";

  public static final String TRACKING_DIFFERENCE_GAP_FILL = "0 0 19 * * MON-FRI";
  public static final String LIMIT_CHECK_GAP_FILL = "0 15 19 * * MON-FRI";
  public static final String INSTRUMENT_RETIREMENT = "0 30 19 * * MON-FRI";
  public static final String TD_ATTRIBUTION_SELF_HEAL = "0 45 19 * * MON-FRI";

  public static final String OWNERSHIP_LIMIT_CHECK = "0 45 7 1-14 * *";

  public static final String FEE_ACCRUAL_POSITION_BACKFILL = "0 25 7 12 3 *";
  public static final String COST_BASIS_CARRIED_TOTAL_REBUILD = "0 0 21 10 12 *";

  public static final String PEVA_RAVA_PHASE_UPDATE = "0 0 7 * * MON-FRI";
  public static final String PEVA_RAVA_FLOW_RECALC = "0 0 9 * * MON-FRI";
  public static final String R16_FLOW_RECALC = "0 30 17 * * MON-FRI";

  public static final String RISK_INDICATOR_DAILY = "0 30 9 * * MON-FRI";
  public static final String KID_CALCULATION_EACH_WORKING_DAY = "0 30 10 * * MON-FRI";
  public static final String INSTRUMENT_FEE_ACCRUAL = "0 0 20 * * *";

  public static final String MODEL_REBALANCE_CHECK = "0 15 9 * * MON-FRI";

  public static final String OFFICIAL_NAV_FETCH = "0 0 8-19 * * *";

  public static final String INVESTMENT_REPORT_PUBLICATION_CHECK = "0 0 9 * * *";
  public static final String FUND_PAGE_DISCLOSURE_CHECK = "0 5 9 * * *";

  public static final String CASH_BUFFER_REVIEW_BEFORE_THE_MORNING_IMPORTS = "0 30 7 1-14 * *";

  public static final String JOB_TRIGGER_POLL = "0 * * * * *";

  public static final String JOB_RUN_RETENTION = "0 40 3 * * *";

  public static final String HEALTH_CHECK_ALERT_POSTING = "30 * * * * *";
}
