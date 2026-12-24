package ee.tuleva.onboarding.investment.officialvalues;

class UnreadableRowException extends RuntimeException {

  UnreadableRowException(int rowNumber, String field) {
    super("row=" + rowNumber + ", field=" + field);
  }
}
