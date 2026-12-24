package ee.tuleva.onboarding.kyc;

import static java.util.Comparator.comparing;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public record ResidenceHistory(List<ResidenceDeclaration> declarations) {

  public ResidenceHistory {
    declarations =
        declarations.stream().sorted(comparing(ResidenceDeclaration::declaredAt)).toList();
  }

  public ResidenceHistory asOf(Instant moment) {
    return new ResidenceHistory(
        declarations.stream()
            .filter(declaration -> !declaration.declaredAt().isAfter(moment))
            .toList());
  }

  public Optional<String> latestCountry() {
    return declarations.reversed().stream()
        .map(ResidenceDeclaration::country)
        .flatMap(Optional::stream)
        .findFirst();
  }

  public ResidenceHistory orElse(ResidenceHistory fallback) {
    return new ResidenceHistory(
        Stream.concat(declarations.stream(), fallback.declarations.stream())
            .map(ResidenceDeclaration::declaredAt)
            .map(
                moment ->
                    new ResidenceDeclaration(
                        moment,
                        asOf(moment)
                            .latestCountry()
                            .or(() -> fallback.asOf(moment).latestCountry())
                            .orElse(null)))
            .toList());
  }

  public boolean declaredAnythingBy(Instant moment) {
    return !asOf(moment).declarations.isEmpty();
  }

  public boolean changedSince(Instant moment) {
    return Stream.concat(asOf(moment).latestCountry().stream(), countriesNamedAfter(moment))
            .distinct()
            .count()
        > 1;
  }

  public boolean firstNamedSince(Instant moment) {
    return asOf(moment).latestCountry().isEmpty()
        && countriesNamedAfter(moment).findAny().isPresent();
  }

  private Stream<String> countriesNamedAfter(Instant moment) {
    return declarations.stream()
        .filter(declaration -> declaration.declaredAt().isAfter(moment))
        .map(ResidenceDeclaration::country)
        .flatMap(Optional::stream);
  }
}
