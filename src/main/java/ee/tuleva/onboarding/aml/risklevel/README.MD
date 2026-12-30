The risk rules live in aml-service; this package asks it and records or acts on its answers. There
is no switch back to the SQL in `database-administration` that computed them before.

`EffectiveRiskLevels.riskLevel` asks aml-service's `GET /v1/risk-levels/effective/{personalCode}`,
and `EffectiveRiskLevels.isHighRiskCompany` asks
`GET /v1/risk-levels/effective/companies/{registryCode}`. What the levels mean and how they are
decided is documented in aml-service.

The call has its own short timeouts, no retry of its own, and a plain `RestClient.builder()`
rather than the application's, so no customizer (Sentry's span and breadcrumb interceptor, the
observation one) sees the URL with the personal code in it. When aml-service cannot answer it
throws `RiskLevelUnavailableException`, whose message carries a reason without the personal code.
A failure that concerns only this person's answer (a 400, which aml-service returns only for a
malformed personal code, or a parsed answer with a missing or unknown value) stops there. Anything
else (a timeout or I/O error, a body that stalls or cannot be read, a 5xx, a 3xx, any other 4xx)
means aml-service itself is failing, and it then throws without asking for
`QUIET_AFTER_AML_SERVICE_FAILED`, so a hanging aml-service costs one timeout per quiet period rather
than one per person. A company is not asked during a quiet period a person's failure started, but
its own failures quiet no one: a failure on the company endpoint alone would otherwise hold back
every person after it, and the few companies cost at most a timeout each. In dev and staging
`DevRiskLevels` answers without asking aml-service.

A person's KYC onboarding risk is assessed while they submit their KYC survey, by
`AmlServiceKycChecker` asking aml-service's `POST /v1/kyc-onboarding/assessments`.
aml-service reads in its own transaction, so `KycSurveyService` commits the survey and the
sanction/PEP screenings `BeforeKycCheckedEvent` writes (the subject's, and a minor's guardians')
before asking, and `AmlServiceKycChecker` refuses to ask inside a transaction. The result is
published only if the survey is still the person's latest (`created_time`, then `id`, as aml-service
orders them), so an older submission's late answer does not overwrite a newer one's; without a
lock, both are still written if the older one's publishing stalls through the newer one's whole
call. The call has its own timeouts (`aml-service.kyc-onboarding-*`) and the retry of
`AmlServiceConfiguration.amlServiceRetryTemplate` on a 5xx or I/O error, which together bound how
long a hanging aml-service holds up a submission.
Open-in-view holds the request's connection through the call, so with the screening before it a
slow submission can still exceed Hikari's leak-detection threshold (a warning). A failure fails the
submission, with the survey and screenings already committed and no `KYC_CHECK` row; a 404 (no such
user or no KYC survey) is not retried. In dev and staging `DevKycChecker` passes every KYC check as
`LOW`, its metadata saying nothing was assessed.

A person's savings fund onboarding held for review (`ON_HOLD`), or rejected, moves on by the
reviewer's decision recorded in aml-service. `OnboardingReviewJob` (savings module) asks
`AmlServiceOnboardingReviews` every five minutes for `GET /v1/tkf-onboarding/outcomes`, the
onboardings whose decisions are settled (`{"code", "type", "outcome"}`, `COMPLETE` or `REJECT`; the
codes come in the body; only persons' are applied so far), and `SavingsFundOnboardingService.applyReview` moves a held one to `COMPLETED` or
`REJECTED` and a rejected one to `COMPLETED` only, with the same events as a survey's completion.
Anything else, such as a pending or completed onboarding, is left as it is. A failed read applies
nothing and the next run asks again; one person's failure does not stop the others. In dev and
staging `DevOnboardingReviews` answers no reviews.

A held TKF redemption payout is released by the AML specialist in aml-service ("Vabasta
väljamakse"), which raises an alert for each hold. `RedemptionReleaseJob` (savings module) polls
`AmlServiceRedemptionReleases` for `GET /v1/redemption-releases` and hands each release to
`RedemptionHoldService`. The answer can be stale by the time it is applied, so a release applies
only to the hold the specialist saw, checked under the row lock
(`RedemptionRequest.isReleasableAs`); otherwise the request stays held and the release is skipped.
`by` and `reason` are stored verbatim in `reviewed_by` and `review_reason`: aml-service closes its
alert by matching them. There is no acknowledgement: a released hold drops out of the answer. A
frozen request is released only through the admin endpoint, which refuses any other. A failed read applies nothing; one release's failure does not stop the others. In dev and
staging `DevRedemptionReleases` answers no releases.

The population register wants a natural person in `X-Road-UserId`, even for a query nobody started
by hand, so the person the automatic guardian lookups (party module) ask as is designated in
aml-service. `AmlServiceRegisterRequester` asks `GET /v1/register-requester` at each run, so a new
designation takes effect at the next run without a deploy, and names that person as the X-Road user
`EE` + their personal code. A 404 means no one is designated and the run looks up no one; a 5xx or
I/O error (retried once), any other 4xx, a missing token or an answer without a valid personal code
throws, and the run looks up no one either. In dev and staging `DevRegisterRequester` designates no
one.

Sanction and PEP screening goes through aml-service (aml-service GH-36):
`AmlServiceSanctionCheckService` is the `PepAndSanctionCheckService`. It asks
`POST /v1/screenings/persons`, `/companies` and `/names`, which answer yente's `results` and
`query`, kept as the checks' metadata, and aml-service's verdict, `sanctionHit` and `pepHit`, which
already counts the person's overrides and decides the checks and outcomes. The call is retried once,
only on a connect failure: a connection never made delivered nothing, so asking again cannot screen
twice. Nothing else is retried, not a 5xx nor a read timeout, as aml-service may already have asked
yente, which it retries itself, and recorded the screening. Its read timeout
(`aml-service.screening-read-timeout`) sits just under aml-service's load balancer idle timeout; a
screening aml-service finishes after it is still recorded there, while the caller counts it failed.
Any failure to get a complete answer throws (see `AmlServiceSanctionCheckService.toMatchResponse`
for what counts as complete), which the callers take for a failed screening; so does a blank name,
which aml-service refuses, so a payer screened by a blank name alone reads as unavailable. Screening
is asked inside transactions too; unlike the KYC assessment it reads nothing the caller wrote, so it
is not refused there. In dev and staging `DevSanctionCheckService` finds no one.

aml-service's `POST /v1/screening-states/persons` answers a person's stored screening state
(aml-service GH-36). Until this service acts on it, `AmlServiceScreeningStateComparison` compares it
with our own decision in shadow and logs one line per comparison, without the person's code; a
failure changes nothing. In dev and staging `DevScreeningStateComparison` compares nothing.

Staging runs no aml-service, so in the `dev` and `staging` profiles nothing asks it: each client
gets the mock named in its section in its place. Every other profile gets the real ones, so a
missing profile cannot quietly give production the fail-open mock.

The `db/dev` stand-ins for the old risk views (`V1_173.1`, `V1_173.2`) are applied migrations, so
they stay, but nothing reads them.
