package ee.tuleva.onboarding.error

import spock.lang.Specification
import spock.lang.Unroll

class ExpectedErrorCodesSpec extends Specification {

  @Unroll
  def "#code is expected user behaviour: #expected"() {
    expect:
    ExpectedErrorCodes.isExpected(code) == expected

    where:
    code                             || expected
    "smart.id.user.refused"          || true
    "smart.id.account.not.found"     || true
    "smart.id.account.unusable"      || true
    "smart.id.timeout"               || true
    "smart.id.wrong.verification.code" || true
    "smart.id.certificate.revoked"   || true
    "mobile.id.cancelled"            || true
    "mobile.id.timeout"              || true
    "mobile.id.no.signal"            || true
    "mobile.id.certificates.revoked" || true
    "mobile.id.phone.number.invalid" || true
    "mobile.id.phone.number.required" || true
    "invalid.mandate.checks.missing" || true
    "invalid.mandate.representing.another.person" || true
    "new.user.flow.signup.error.email.duplicate" || true
    "gift.amount.invalid"            || true
    "payment.channel.invalid"        || true
    "signature.already.signed"       || true
    "signature.not.signed"           || true
    "signature.not.awaited"          || true
    "signature.session.entity.mismatch"         || true
    "id.card.signature.invalid"                 || true
    "id.card.signing.certificate.invalid"       || true
    "id.card.signing.certificate.mismatch"      || true
    "id.card.signing.certificate.revoked"       || true
    "id.card.signing.hash.function.unsupported" || true
    "insurance.transfer.form.end.date.passed"   || true
    "insurance.transfer.form.id.document.issued.in.future" || true
    "insurance.transfer.form.id.document.expired"          || true

    "mobile.id.configuration.error"  || false
    "mobile.id.communication.error"  || false
    "mobile.id.internal.error"       || false
    "mobile.id.error"                || false
    "smart.id.technical.error"       || false
    "smart.id.validation.failed"     || false
    "epis.message.exception"         || false
    "something.completely.unknown"   || false
  }

  def "an absent error code is not treated as expected"() {
    expect:
    !ExpectedErrorCodes.isExpected(null)
  }

  @Unroll
  def "codes #codes are all expected: #expected"() {
    expect:
    ExpectedErrorCodes.areAllExpected(codes) == expected

    where:
    codes                                                    || expected
    ["smart.id.user.refused"]                                || true
    ["smart.id.user.refused", "mobile.id.cancelled"]         || true
    ["smart.id.user.refused", "mobile.id.internal.error"]    || false
    ["mobile.id.internal.error", "smart.id.user.refused"]    || false
    ["mobile.id.internal.error"]                             || false
    []                                                       || false
  }
}
