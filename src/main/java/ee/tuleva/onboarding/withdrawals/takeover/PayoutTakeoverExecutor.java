package ee.tuleva.onboarding.withdrawals.takeover;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
class PayoutTakeoverExecutor {

  private final Executor threads;

  @Autowired
  PayoutTakeoverExecutor(final PayoutTakeoverProperties properties) {
    this(bounded(properties.threads(), properties.queueCapacity()));
  }

  PayoutTakeoverExecutor(final Executor threads) {
    this.threads = threads;
  }

  static ExecutorService bounded(int threads, int queueCapacity) {
    return new ThreadPoolExecutor(
        threads,
        threads,
        0,
        MILLISECONDS,
        new ArrayBlockingQueue<>(queueCapacity),
        Thread.ofPlatform().name("payout-takeover-", 1).factory());
  }

  void execute(Runnable work) {
    threads.execute(work);
  }

  @PreDestroy
  void stop() {
    if (threads instanceof ExecutorService service) {
      service.shutdownNow();
    }
  }
}
