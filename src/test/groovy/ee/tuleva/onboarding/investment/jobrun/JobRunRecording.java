package ee.tuleva.onboarding.investment.jobrun;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({JobRunRecorder.class, JobRunLog.class})
public class JobRunRecording {}
