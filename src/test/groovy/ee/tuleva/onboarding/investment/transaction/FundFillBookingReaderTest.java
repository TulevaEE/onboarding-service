package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FundFillBookingReaderTest {

  @Mock private FundPositionRepository fundPositionRepository;
  @Mock private OpenTradeSource openTradeSource;
  @Mock private UnsettledTradeReader unsettledTradeReader;
  @Mock private TransactionOrderRepository orderRepository;
  @Mock private TransactionExecutionRepository executionRepository;

  @InjectMocks private FundFillBookingReader reader;

  @Test
  void withNoOpenOrder_readsNoReportAndBooksNothing() {
    var bookings = reader.read(TUK75, LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 22));

    assertThat(bookings).isEqualTo(FundFillBookings.none());
    verifyNoInteractions(fundPositionRepository, openTradeSource, unsettledTradeReader);
  }
}
