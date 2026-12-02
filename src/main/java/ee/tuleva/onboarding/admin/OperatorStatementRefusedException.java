package ee.tuleva.onboarding.admin;

class OperatorStatementRefusedException extends RuntimeException {

  private final OperatorStatementRefusal refusal;

  OperatorStatementRefusedException(OperatorStatementRefusal refusal) {
    super("Operator statement refused: refusal=" + refusal);
    this.refusal = refusal;
  }

  OperatorStatementRefusedException(OperatorStatementRefusal refusal, Throwable cause) {
    super("Operator statement refused: refusal=" + refusal, cause);
    this.refusal = refusal;
  }

  OperatorStatementRefusal refusal() {
    return refusal;
  }
}
