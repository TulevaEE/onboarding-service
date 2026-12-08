package ee.tuleva.onboarding.investment.kid;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

record ComposedKidFigures(@JsonUnwrapped KidFigures figures, CostComposition composition) {}
