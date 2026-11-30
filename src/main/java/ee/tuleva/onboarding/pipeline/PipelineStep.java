package ee.tuleva.onboarding.pipeline;

import java.util.List;

public final class PipelineStep {

  private PipelineStep() {}

  public static final String REPORT_IMPORT = "Report Import";
  public static final String POSITION_IMPORT = "Position Import";
  public static final String FEE_ACCRUAL_SYNC = "Fee Accrual Sync";
  public static final String INSTRUMENT_FEE_ACCRUAL = "Instrument Fee Accrual";
  public static final String NAV_CALCULATION = "NAV Calculation";
  public static final String REPORT_PERSIST = "Report Persist";
  public static final String TRACKING_DIFFERENCE = "Tracking Difference";
  public static final String REPORT_EMAIL = "Report Email";
  public static final String LIMIT_CHECK = "Limit Check";
  public static final String HEALTH_CHECK = "Health Check";
  public static final String FEE_CHECK = "Fee Check";
  public static final String EXECUTION_MATCHING = "Execution Matching";

  public static final List<String> IMPORT_PIPELINE =
      List.of(
          REPORT_IMPORT,
          POSITION_IMPORT,
          HEALTH_CHECK,
          EXECUTION_MATCHING,
          FEE_ACCRUAL_SYNC,
          INSTRUMENT_FEE_ACCRUAL);

  public static final List<String> NAV_PIPELINE =
      List.of(
          NAV_CALCULATION,
          REPORT_PERSIST,
          TRACKING_DIFFERENCE,
          REPORT_EMAIL,
          LIMIT_CHECK,
          FEE_CHECK);
}
