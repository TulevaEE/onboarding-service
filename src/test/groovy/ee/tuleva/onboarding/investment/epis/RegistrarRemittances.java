package ee.tuleva.onboarding.investment.epis;

public final class RegistrarRemittances {

  public static final String FUND_PENSION = "Fondipensioni maksete lunastamine";
  public static final String ONE_OFF_WITHDRAWAL = "Ühekordsete maksete osakute lunastamine";
  public static final String INHERITANCE = "Pensionifondi pärimisel osakute lunastamine";
  public static final String TRANSFER_TO_INSURANCE =
      "Kindlustuslepingusse kandmiseks osakute lunastamine";
  public static final String THIRD_PILLAR_REDEMPTION = "Osakute lunastamine";
  public static final String THIRD_PILLAR_SWITCH = "Osakute vahetamine";
  public static final String FUND_SWITCH = "Vahetamise osakute lunastamine";
  public static final String SECOND_PILLAR_EXIT = "RAVA osakute lunastamine";
  public static final String UNRECOGNISED = "Synthetic payout reason nobody mapped";

  private RegistrarRemittances() {}
}
