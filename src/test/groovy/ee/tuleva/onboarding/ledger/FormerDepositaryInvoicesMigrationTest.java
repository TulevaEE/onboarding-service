package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.SystemAccount.BANK_FEE;
import static ee.tuleva.onboarding.ledger.SystemAccount.FORMER_DEPOSITARY_FEE;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.ledger.FundBankLedger.BankCharge;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;

@DataJpaTest
@Import(LedgerJpaTestConfiguration.class)
class FormerDepositaryInvoicesMigrationTest {

  private static final String MIGRATION_SCRIPT =
      "db/migration/V1_456__book_former_depositary_invoices_off_bank_fees.sql";
  private static final UUID TUV100_SECURITIES_ACCOUNT_FEES_FOR_FEBRUARY =
      UUID.fromString("da765135-a69d-302a-82b9-54a860b6a4d5");
  private static final UUID TUV100_INVOICE_OF_MARCH_18 =
      UUID.fromString("c4b3799a-5f9b-370c-af12-ae0db845ad38");
  private static final UUID TUK00_INVOICE_OF_MARCH_3 =
      UUID.fromString("5a8b4f18-386b-350a-9755-249c4ce3eb88");

  @Autowired FundBankLedger fundBankLedger;
  @Autowired LedgerService ledgerService;
  @Autowired DataSource dataSource;

  @Test
  void theFormerDepositarysInvoicesLeaveTheBankFeesAndTheSebFeesStay() {
    bankFee(TUV100, "-9676.30", TUV100_SECURITIES_ACCOUNT_FEES_FOR_FEBRUARY, 5);
    bankFee(TUV100, "-515.45", TUV100_INVOICE_OF_MARCH_18, 31);
    bankFee(TUV100, "-2.70", randomUUID(), 31);
    bankFee(TUK00, "-40.00", TUK00_INVOICE_OF_MARCH_3, 5);

    runTheMigration();

    assertThat(balance(FORMER_DEPOSITARY_FEE, TUV100)).isEqualByComparingTo("10191.75");
    assertThat(balance(BANK_FEE, TUV100)).isEqualByComparingTo("2.70");
    assertThat(balance(FORMER_DEPOSITARY_FEE, TUK00)).isEqualByComparingTo("40.00");
    assertThat(balance(BANK_FEE, TUK00)).isZero();
    assertThat(balance(FUND_INVESTMENT_CASH_CLEARING, TUV100)).isEqualByComparingTo("-10194.45");
  }

  @Test
  void runningItAgainChangesNothing() {
    bankFee(TUV100, "-9676.30", TUV100_SECURITIES_ACCOUNT_FEES_FOR_FEBRUARY, 5);

    runTheMigration();
    runTheMigration();

    assertThat(balance(FORMER_DEPOSITARY_FEE, TUV100)).isEqualByComparingTo("9676.30");
    assertThat(balance(BANK_FEE, TUV100)).isZero();
  }

  private void bankFee(TulevaFund fund, String amount, UUID externalReference, int dayOfMarch) {
    fundBankLedger.recordCharge(
        BankCharge.BANK_FEE,
        fund,
        new BigDecimal(amount),
        externalReference,
        FUND_INVESTMENT_CASH_CLEARING,
        LocalDate.of(2026, 3, dayOfMarch),
        "Arve");
  }

  private BigDecimal balance(SystemAccount account, TulevaFund fund) {
    return ledgerService.getSystemAccount(account, fund).getBalance();
  }

  private void runTheMigration() {
    ScriptUtils.executeSqlScript(
        DataSourceUtils.getConnection(dataSource), new ClassPathResource(MIGRATION_SCRIPT));
  }
}
