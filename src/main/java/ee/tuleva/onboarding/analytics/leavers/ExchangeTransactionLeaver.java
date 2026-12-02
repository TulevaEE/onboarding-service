package ee.tuleva.onboarding.analytics.leavers;

import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.user.Emailable;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Getter;

@Builder
public record ExchangeTransactionLeaver(
    String currentFund,
    String newFund,
    @Getter String personalCode,
    @Getter String firstName,
    @Getter String lastName,
    Double shareAmount,
    Double sharePercentage,
    LocalDate reportingDate,
    LocalDate dateCreated,
    Double fundOngoingChargesFigure,
    String fundNameEstonian,
    @Getter String email,
    String language,
    @Getter LocalDateTime lastEmailSentDate)
    implements Person, Emailable {}
