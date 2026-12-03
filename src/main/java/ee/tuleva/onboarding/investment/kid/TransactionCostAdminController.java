package ee.tuleva.onboarding.investment.kid;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import ee.tuleva.onboarding.admin.AdminTokenValidator;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/admin/kid/{fund}/transaction-costs")
@RequiredArgsConstructor
@Profile("!staging")
class TransactionCostAdminController {

  private final AdminTokenValidator tokenValidator;
  private final TransactionCostService transactionCostService;
  private final TransactionCostRepository transactionCostRepository;

  @PostMapping("/actual")
  StoredTransactionCost actual(
      @RequestHeader("X-Admin-Token") String token,
      @PathVariable TulevaFund fund,
      @RequestParam LocalDate from,
      @RequestParam LocalDate to) {
    tokenValidator.validateWithOpsAccess(token);
    return answering(() -> transactionCostService.calculateAndStoreActual(fund, from, to));
  }

  @PostMapping("/kid-figure")
  StoredTransactionCost kidFigure(
      @RequestHeader("X-Admin-Token") String token,
      @PathVariable TulevaFund fund,
      @RequestParam LocalDate dataDate) {
    tokenValidator.validateWithOpsAccess(token);
    return answering(() -> transactionCostService.calculateAndStoreKidFigure(fund, dataDate));
  }

  @GetMapping("/{id}")
  StoredTransactionCost stored(
      @RequestHeader("X-Admin-Token") String token,
      @PathVariable TulevaFund fund,
      @PathVariable long id) {
    tokenValidator.validateWithOpsAccess(token);
    return transactionCostRepository
        .findById(id)
        .filter(stored -> stored.fund() == fund)
        .orElseThrow(
            () ->
                new ResponseStatusException(
                    NOT_FOUND,
                    "No KID transaction cost calculation: fund=%s, id=%d".formatted(fund, id)));
  }

  private static StoredTransactionCost answering(Supplier<StoredTransactionCost> calculation) {
    try {
      return calculation.get();
    } catch (InvalidKidRequestException invalid) {
      throw new ResponseStatusException(BAD_REQUEST, invalid.getMessage(), invalid);
    } catch (KidCalculationRefusedException refusal) {
      throw new ResponseStatusException(CONFLICT, refusal.getMessage(), refusal);
    }
  }
}
