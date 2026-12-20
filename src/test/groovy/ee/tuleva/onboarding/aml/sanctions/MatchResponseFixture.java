package ee.tuleva.onboarding.aml.sanctions;

public class MatchResponseFixture {

  public static MatchResponse withVerdict(MatchResponse response, AmlServiceVerdict verdict) {
    return new MatchResponse(response.results(), response.query(), verdict);
  }
}
