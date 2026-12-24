package ee.tuleva.onboarding.investment.event.trigger;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.stereotype.Component;

@Component
class JobRerunThreads {

  private static final Duration RUNNING_RERUNS_ARE_AWAITED_ON_SHUTDOWN_FOR = Duration.ofMinutes(1);

  private final ExecutorService threads;

  JobRerunThreads() {
    this(Executors.newVirtualThreadPerTaskExecutor());
  }

  JobRerunThreads(ExecutorService threads) {
    this.threads = threads;
  }

  void start(Runnable rerun) {
    threads.execute(rerun);
  }

  @PreDestroy
  void stop() throws InterruptedException {
    threads.shutdown();
    threads.awaitTermination(RUNNING_RERUNS_ARE_AWAITED_ON_SHUTDOWN_FOR.toMillis(), MILLISECONDS);
  }
}
