package ee.tuleva.onboarding.config.openinview;

import java.util.Optional;
import org.hibernate.Interceptor;
import org.hibernate.engine.spi.SessionImplementor;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;

record OpenInViewSession(EntityManagerHolder holder, SessionEntities entities) {

  static Optional<OpenInViewSession> heldAcrossTransactionsWith(Interceptor interceptor) {
    if (RequestContextHolder.getRequestAttributes() == null) {
      return Optional.empty();
    }
    return TransactionSynchronizationManager.getResourceMap().values().stream()
        .filter(EntityManagerHolder.class::isInstance)
        .map(EntityManagerHolder.class::cast)
        .filter(holder -> !holder.isSynchronizedWithTransaction())
        .map(
            holder ->
                new OpenInViewSession(
                    holder,
                    new SessionEntities(
                        holder.getEntityManager().unwrap(SessionImplementor.class))))
        .filter(candidate -> candidate.entities().isInterceptedBy(interceptor))
        .findFirst();
  }

  boolean inTransaction() {
    return holder.isSynchronizedWithTransaction();
  }
}
