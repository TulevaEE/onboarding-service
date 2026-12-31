package ee.tuleva.onboarding.institutionalsector;

import java.time.LocalDate;
import java.util.List;

record EconomicUnitList(LocalDate listDate, List<InstitutionalSector> sectors) {}
