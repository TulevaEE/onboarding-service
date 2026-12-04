package ee.tuleva.onboarding.investment.transaction;

import org.jspecify.annotations.NullMarked;

@NullMarked
sealed interface Actor {

  default String recordedAs() {
    return switch (this) {
      case TokenOperator operator -> operator.name();
      case StatementOperator operator -> operator.email();
    };
  }

  default String loggedAs() {
    return switch (this) {
      case TokenOperator operator -> operator.name();
      case StatementOperator operator -> "operator-statement:" + operator.jti();
    };
  }

  record TokenOperator(String name) implements Actor {}

  record StatementOperator(String email, String name, String jti) implements Actor {

    OrderSender sender() {
      return new OrderSender(email, name);
    }
  }
}
