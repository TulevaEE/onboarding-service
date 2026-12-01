package ee.tuleva.onboarding.epis.application;

import ee.tuleva.onboarding.applicationtype.ApplicationType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ApplicationResponse {
  private boolean successful;
  private @Nullable Integer errorCode;
  private @Nullable String errorMessage;
  private @Nullable String errorMessageEst;
  private ApplicationType applicationType;
  private String processId;
}
