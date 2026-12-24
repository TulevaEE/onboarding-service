package ee.tuleva.onboarding.investment.transaction.export;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CustodianOrderEmailDrafts {

  private final CustodianOrderMessageFactory messageFactory;

  public List<OrderEmailDraft> of(DraftDay day) {
    return OrderEmail.carrying(day.brokerFiles()).stream()
        .map(email -> messageFactory.draft(day, email))
        .toList();
  }
}
