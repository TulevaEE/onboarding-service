package ee.tuleva.onboarding.investment.officialvalues;

interface IsinRow extends FundRow {

  String isin();

  @Override
  default RowKey key() {
    return new RowKey(fund(), isin());
  }
}
