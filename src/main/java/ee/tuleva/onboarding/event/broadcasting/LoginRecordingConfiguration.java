package ee.tuleva.onboarding.event.broadcasting;

import java.util.concurrent.RejectedExecutionHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
class LoginRecordingConfiguration {

  static final String LOGIN_RECORDING_EXECUTOR = "loginRecordingExecutor";
  static final int LOGINS_RECORDED_AT_ONCE = 10;

  private static final int NO_QUEUE = 0;
  private static final int NO_IDLE_THREADS = 0;
  private static final int LONGEST_REGISTRY_READ_SECONDS = 60;
  private static final RejectedExecutionHandler RECORD_ON_THE_REQUEST_THREAD =
      (recording, executor) -> recording.run();

  @Bean(name = LOGIN_RECORDING_EXECUTOR, defaultCandidate = false)
  ThreadPoolTaskExecutor loginRecordingExecutor() {
    var executor = new ThreadPoolTaskExecutor();
    executor.setThreadNamePrefix("LoginRecording-");
    executor.setCorePoolSize(NO_IDLE_THREADS);
    executor.setMaxPoolSize(LOGINS_RECORDED_AT_ONCE);
    executor.setQueueCapacity(NO_QUEUE);
    executor.setRejectedExecutionHandler(RECORD_ON_THE_REQUEST_THREAD);
    executor.setAcceptTasksAfterContextClose(true);
    executor.setWaitForTasksToCompleteOnShutdown(true);
    executor.setAwaitTerminationSeconds(LONGEST_REGISTRY_READ_SECONDS);
    return executor;
  }
}
