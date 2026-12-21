# Onboarding-service

[![CI](https://github.com/TulevaEE/onboarding-service/actions/workflows/ci.yml/badge.svg?branch=master)](https://github.com/TulevaEE/onboarding-service/actions/workflows/ci.yml?query=branch%3Amaster)
[![Known Vulnerabilities](https://snyk.io/test/github/TulevaEE/onboarding-service/badge.svg)](https://snyk.io/test/github/TulevaEE/onboarding-service)
[![codecov](https://codecov.io/gh/TulevaEE/onboarding-service/branch/master/graph/badge.svg)](https://codecov.io/gh/TulevaEE/onboarding-service)

## Architecture

```mermaid
flowchart TB
    Browser["🌐 Customer Browser"] --> CF["CloudFlare · pension.tuleva.ee"]

    CF -- "/api/*" --> ALB
    CF -- "/*" --> S3Web[("S3 · React/Redux")]

    subgraph AWS["☁️ AWS · eu-central-1"]
        ALB["Application Load Balancer"] --> Svc["onboarding-service<br/><small>Elastic Container Service · Fargate</small>"]
        Svc --> RDS[("PostgreSQL<br/><small>Relational Database Service</small>")]
        Svc --> S3[("S3 · Analytics, Truststore")]
        Svc --> Secrets["Secrets Manager"]
        Svc --> Epis["epis-service<br/><small>Elastic Container Service · Fargate</small>"]
        CW["CloudWatch Logs"]
    end

    subgraph Integrations["External Integrations"]
        subgraph Auth["🔐 Authentication"]
            SmartID["Smart-ID"] ~~~ MobileID["Mobile-ID"] ~~~ OCSP["OCSP · ID-card"]
        end
        subgraph Finance["💳 Financial"]
            SEB["SEB Gateway"] ~~~ Montonio ~~~ PKStats["PK Statistics"]
        end
        subgraph Data["📊 Fund Data"]
            Morningstar ~~~ EODHD ~~~ Yahoo["Yahoo Finance"]
            Euronext ~~~ XETRA["Deutsche Börse"] ~~~ BlackRock
        end
        subgraph Comply["📋 Compliance"]
            Ariregister["Äriregister"] ~~~ AmlService["aml-service"]
        end
        subgraph Notify["📨 Notifications & Storage"]
            Mandrill["Mandrill / Mailchimp"] ~~~ Slack ~~~ GDrive["Google Drive"]
        end
    end

    Svc --> Integrations

    subgraph DevOps["🔧 Dev / Ops"]
        GitHub["GitHub"] -- push --> Actions["GitHub Actions"]
        Actions -- push --> ECR["Elastic Container Registry"] -- deploy --> Svc & Epis
    end

    Epis -- HTTPS / VPN --> PK["Pensionikeskus · EPIS"]
    AWS -. errors .-> Sentry
    Sentry ~~~ DevOps

    classDef svc fill:#4a90d9,stroke:#2c5f8a,color:#fff
    classDef db fill:#2d8659,stroke:#1a5c3a,color:#fff
    classDef ext fill:#e8a838,stroke:#b07d1e,color:#fff
    classDef cdn fill:#9b59b6,stroke:#6c3483,color:#fff
    classDef vpn fill:#e74c3c,stroke:#a93226,color:#fff

    class Svc,Epis svc
    class RDS,S3,S3Web,CW db
    class SmartID,MobileID,OCSP,SEB,Montonio,PKStats,Morningstar,EODHD,Yahoo,Euronext,XETRA,BlackRock,Ariregister,AmlService,Mandrill,Slack,GDrive ext
    class CF,ALB cdn
    class PK vpn
```

## Prerequisites

- JDK 25
- Groovy
- Git
- Gradle
- Lombok
- IntelliJ
- [AWS Toolkit for IntelliJ](https://aws.amazon.com/intellij/)
- Docker

## Tech stack

**Database**

PostgreSQL

Running locally with Docker: `docker compose up database -d`

**Spring Profile**

IMPORTANT: Set your Spring active profile to `dev` - this will also run DB schema/dev data migration

**Backend**

Java 25, Spring Boot, Gradle, Spock for testing

Running locally: `./gradlew bootRun`

**Modularity**

Spring Modulith enforces module boundaries between packages. Run `./gradlew test --tests ModularityTest` to verify module structure and generate documentation in `build/spring-modulith-docs/`.

**Testing**

Tests can run against either H2 in-memory database or PostgreSQL via Testcontainers:

- `./gradlew test` - runs against H2 in-memory database (default, fast)
- `SPRING_PROFILES_ACTIVE=pg,test ./gradlew test` - runs against PostgreSQL via Testcontainers (requires Docker to be running)

Some tests require PostgreSQL-specific features (jsonb, advanced queries) and will be skipped when running against H2. These tests are annotated with `@Requires` to only run when the `pg` or `ci` profile is active.

**Note:** Docker must be running for Testcontainers to work when using the `pg` profile.

**Frontend**

React, TypeScript, scss, custom bootstrap, react-testing-library

**Exception Monitoring**

Sentry

**Analytics**

Google Analytics / Mixpanel

**Hosting**

AWS ECS Fargate (production and staging)

**Infrastructure as Code**

Terraform configurations are stored in S3, not committed to Git. See [Infrastructure Management](#infrastructure-management) below.

**Continuous Integration**

GitHub Actions (`.github/workflows/ci.yml`)

**Production Logs**

CloudWatch (`/ecs/onboarding-service-production`, `/ecs/onboarding-service-staging`)

### API

Authentication: oAuth2 with Mobile-ID, ID-card and Smart-ID

[Swagger UI](https://onboarding-service.tuleva.ee/swagger-ui/index.html)

[Postman API collection](reference/api.postman_collection) (outdated)


### Build pipeline

**Production:**
Merge GitHub pull request to master -> build in GitHub Actions -> auto-redeploy (if build is green)

The image is pushed with the commit SHA as its only tag. `tag-ecs-latest` then moves `ecs-latest`
(which the ECS task definitions run) and `latest` to master's newest commit that has an image, one run
at a time and never backwards, so an older commit whose build finishes last cannot replace a newer
one. `deploy-ecs-staging` and `deploy-ecs-production` deploy whatever `ecs-latest` holds when they
start. Re-running either job redeploys the current image, never an older one.

To roll back, run the **Roll back** workflow on master with the full SHA of the earlier master commit
to run again: it moves `ecs-latest` back to that commit's image and deploys staging and production.
It refuses to start while a master CI run is in progress, since that run would move `ecs-latest`
forward again: cancel the run or let it finish first. The next push to master, or a re-run of
`tag-ecs-latest`, moves `ecs-latest` forward again, so revert or fix the bad commit as well.

### How to add new pension funds?
1. Add the new fund to the `funds` database table.

### Development notes

Code style:
[Java](https://github.com/google/styleguide/blob/gh-pages/intellij-java-google-style.xml),
[Kotlin](https://github.com/pinterest/ktlint#-with-intellij-idea)

If you don't want to run epis-service,
then you can use `mock` spring profile to mock EpisService, and adjust `MockEpisService` to your needs.

### Common Issues

`error="unsupported_grant_type", error_description="Unsupported grant type: mobile_id"`

Make sure you are running against the right backend environment (dev or prod).
- If you do `npm run develop` your `package.json` must proxy to `http://localhost:9000`
- If you do `npm run develop-production` your `package.json` must proxy to `https://onboarding-service.tuleva.ee`

### Known Issues

- Digital signing does not work in the dev environment. Use the production
 configuration to test it locally. See `DigiDocConfiguration.digiDocConfigDev()` and
  `smartid.rp-api-url`, `smartid.relyingPartyUUID`, `smartid.relyingPartyName`, `smartid.scheme-name` and
   `smartid.trusted-ca-certificates` config values in `application.yml` and change them to production
   values. Use VPN for testing.

### Caveats

When updating Spring Boot, sometimes you need to remove all of the existing access tokens from the
`oauth_access_token` database table. However, there's one special token granted for tuleva.ee which
allows it to fetch Fund NAV values and register new users. In order to generate a new token, you need to:
token by
```
curl --location --request POST 'https://pension.tuleva.ee/api/oauth/token' \
--header 'Authorization: Basic <base64 of client_id:client_secret>' \
--data-urlencode 'grant_type=client_credentials' \
--data-urlencode 'client_id=tuleva.ee'
```
and then [update the token values](https://github.com/TulevaEE/wordpress-theme/commit/1796c1ba7c926847ff0edb3b9f8a61e273d40018) in the WordPress Tuleva template.

### SEB Gateway

#### Certificates
Download `test-seb-keystore.p12` from `tuleva-secrets` in S3 and place it in `test_keys`.

### Testing ID-card Authentication

ID-card authentication uses Web eID: the browser extension talks to the native application,
which signs a challenge nonce, and the backend validates the returned authentication token in
`WebEidConfiguration`. Test with a real ID card and the Web eID browser extension on the login
screen; there is no mutual-TLS `/idLogin` endpoint.

### AWS Profile
WE use AWS SSO, to get it working properly you need to configure the profile first either by running `aws configure sso` or
pasting the following into `~/.aws/config`:
```ini
[profile tuleva]
region = eu-central-1
output = json
sso_start_url = https://tuleva.awsapps.com/start
sso_region = eu-central-1
sso_account_id = 641866833894
sso_role_name = AdministratorAccess
```

### VPN

We use AWS Client VPN. To get started, log into [AWS SSO Portal](https://tuleva.awsapps.com/start) and follow VPN Client Self Service instructions.

### Connecting to the database

- Establish VPN connection
- Configure AWS Profile and login `aws sso login`
- Connect to the DB using AWS IAM authentication where user is `iamuser` and profile `tuleva`.

### Development Environment
Configuration is available AWS S3 `s3://tulevasecrets/development-configuration/`



## Certificate upgrade

### RDS

1. Update `.pem` file in `etc/docker`
2. If file was renamed, rename it in `gradle/packaging.gradle.kts`

In case file has multiple certificate chains, `import-certs.sh` will add all of them.

### Smart-ID

Smart-ID runs on SK's RP API v3 through `ee.sk.smartid:smart-id-java-client`.

- Login uses the anonymous device-link flow: a QR code on desktop, a same-device link on phones. The
  personal-code push login is only offered on a browser that has already completed a device-link login the
  person asked it to remember (the host-only `__Host-REMEMBERED_BROWSER` cookie, which only the host serving the app
  receives), because a push can otherwise be triggered remotely by anyone
  who knows the personal code.
- Signing stays notification-based. The signing certificate is fetched silently by document number when
  the user logged in with Smart-ID, otherwise a certificate choice is pushed to the app first. Signatures
  are requested with `sha256WithRSAEncryption` because DigiDoc4j 6.1 cannot finalize RSASSA-PSS signatures.
- Two trust stores are involved. TLS to the RP API uses `truststore.jks` (see below). User certificates are
  validated against SK's CA certificates bundled under `src/main/resources/smart-id/live` and `smart-id/demo`,
  selected by `smartid.trusted-ca-certificates`. `smartid.scheme-name` must match the environment
  (`smart-id-demo` on `sid.demo.sk.ee`, `smart-id` in production), otherwise every signature check fails.
- After SK's login response validates, the authentication certificate's revocation status is checked at the
  OCSP responder named in its AIA, against the issuing CA from the same bundle, with a nonce
  (`SmartIdCertificateRevocationCheck`). REVOKED or UNKNOWN refuses the login as `smart.id.certificate.revoked`;
  an unreachable responder or an answer that does not verify refuses it as `smart.id.technical.error`. SK's demo
  responder answers for demo certificates, so the check runs in every environment.
- The same-device flow returns to `smartid.callback-url`, which has to be an `https://` URL of the frontend.
- Demo test accounts and their outcomes: https://sk-eid.github.io/smart-id-documentation/test_accounts.html

### Remembered browser

A browser is remembered only when the person asks for it, per login: the "remember me" checkbox is unchecked by
default, because remembering rests on consent and a pre-ticked box is not consent. The choice travels as
`rememberMe` (absent means `false`) on the Smart-ID device-link start (`POST /v1/smart-id/login`) and on the
Mobile-ID start (`POST /authenticate`), and it is kept in the server-side login session (`SmartIdSession`,
`MobileIDSession`) until the login completes, so it cannot be changed in between. A login completed without it sets
or renews no cookie, and forgets what this browser remembers for that personal code (the Smart-ID account, or the
Mobile-ID phone). A Smart-ID push login comes from a browser that is already remembered and carries that forward.

`__Host-REMEMBERED_BROWSER` (HttpOnly, Secure, SameSite=Lax, Path=/, no Domain) holds 32 random bytes; only their
SHA-256 is stored, in `remembered_browser`, and the token is replaced on every login that remembers something.
What a browser remembers lives server-side next to it:

- one Smart-ID account (`remembered_smart_id_account`), for 90 days from the last device-link login that asked to
  be remembered, which is what offers the push login;
- per personal code, the phone number and first name of the last successful Mobile-ID login that asked to be remembered
  (`remembered_mobile_id_phone`), for 12 months from the last such login. `POST /v1/mobile-id/login/remembered` only says whether one exists, and a
  Mobile-ID start without a phone number uses it. `GET /v1/mobile-id/login/remembered-person` offers the person remembered last by
  first name alone, `POST` on it starts their Mobile-ID login without the identity code or phone ever reaching the browser, and
  `DELETE` forgets them on this browser. A start from a remembered number is limited to one per browser
  every 10 seconds unless the one before has ended, and a remembered number Mobile-ID answers NOT_MID_CLIENT for is forgotten.

`RememberedBrowserPurgeJob` erases expired entries and browsers nightly.

### Smart-ID, Mobile-ID, ID-card TLS trust store
1. Install keystore explorer if missing `brew install --cask keystore-explorer` or use command line `keytool`
2. Navigate to the `tulevasecrets` S3 bucket, open either `staging` or `development` directory, download `truststore.jks`.
3. Add new certs and upload new version back to S3 bucket.
   * If there are errors with multiple certificates, either remove or split them by opening the `.pem` file with a text editor.
     * For example a root cert might be added (unnecessarily for our use case) to the cert you are trying to add to the truststore
   * When changing `staging` certs, also add them to `src/test_keys/truststore.jks` for your local `dev` environment.
4. **For ECS (primary)**: Truststore is downloaded from S3 during container startup via entrypoint script. Redeploy by re-running `deploy-ecs-production` (or `deploy-ecs-staging`) in GitHub Actions, or force a new deployment.
5. **For Beanstalk (legacy)**: Do a clean deploy to ensure that new EC2 instance is spun up, and S3 files defined in `.ebextensions/keystore.config` are copied over.


### PostgreSQL <-> H2 compatibility for integration tests

PostgreSQL (used while running the application) and H2 (used while running integration tests) have slightly different support for features, requiring some to be stubbed.  
When adding a new migration for H2 <-> Postgres compatibility, the name must be `V1_{n-1}_1__.sql` for Flyway to execute the compatibility migration **before** it tries to execute the migration numbered `n`, for which the compatibility migration is required.

### Adding mandrill emails

1. Create email type with unique template name.
2. In [Mailchimp](mailchimp.com), under Content -> Email templates, add a template with the same name and `_et`
   and `_en` prefix for languages. Click dropdown arrow in list view -> Send to mandrill.

* Use available merge vars as well.

3. In [Mandrill](mandrillapp.com), add a subject line for both templates.

#### References

[Web eID](https://www.id.ee/en/article/web-eid/) (ID card authentication and signing in the browser)

[web-eid.js](https://github.com/web-eid/web-eid.js) (frontend library: `authenticate`, `getSigningCertificate`, `sign`)

[web-eid-authtoken-validation-java](https://github.com/web-eid/web-eid-authtoken-validation-java) (backend authentication token validation)

[Web eID system architecture](https://github.com/web-eid/web-eid-system-architecture-doc)

[digidoc4j](https://github.com/open-eid/digidoc4j) (container building and signature finalization)

[Test Authentication Methods](https://www.id.ee/en/article/testing-the-services/)

[Test Mobile ID](https://demo.sk.ee/MIDCertsReg/)

[Test ID Card](https://demo.sk.ee/upload_cert/)

[Smart-ID RP API v3 documentation](https://sk-eid.github.io/smart-id-documentation/)

[Smart-ID demo test accounts](https://sk-eid.github.io/smart-id-documentation/test_accounts.html)

[Smart-ID and Mobile-ID test data](https://dokobit.support.signicat.com/hc/en-us/articles/20067528968476-Mobile-ID-and-Smart-ID-test-data)

# Infrastructure Management

## ECS Infrastructure

Production and staging environments run on **AWS ECS Fargate** managed via Terraform.

**Current Status (Nov 2025)**:
- ✅ Production: Running on ECS (`pension.tuleva.ee`, `onboarding-service.tuleva.ee`)
- ✅ Staging: Running on ECS (`staging.tuleva.ee`)
- ⏳ Beanstalk: Scaled to zero, pending decommission

**Key Resources**:
- ECS Cluster: `onboarding-service-cluster`
- Production Logs: `/ecs/onboarding-service-production`
- Staging Logs: `/ecs/onboarding-service-staging`

## Terraform Files in S3

Terraform configuration files are stored in S3

Location: `s3://tuleva-infrastructure/onboarding-service/terraform/`

### Setting Up Terraform on Your Machine

**First time setup**:
```bash
# 1. Navigate to terraform directory and set AWS_PROFILE
cd infrastructure/terraform
aws configure sso #if needed
export AWS_PROFILE=<your profile>

# 2. Set permissions
chmod +x download-terraform-from-s3.sh

# 3. Download all terraform files
./download-terraform-from-s3.sh

# 4. Initialize terraform
terraform init

# 5. You're ready!
terraform plan -var-file=staging.tfvars
```

### Working with Terraform

**After making changes**:
```bash
# Test your changes
terraform plan -var-file=staging.tfvars

# Apply if good
terraform apply -var-file=staging.tfvars

# Upload to S3 for team
./upload-terraform-to-s3.sh
```

**Getting latest changes from team**:
```bash
./download-terraform-from-s3.sh
```

### Available Scripts

- `setup-infrastructure-bucket.sh` - One-time S3 bucket setup (already done)
- `upload-terraform-to-s3.sh` - Upload your terraform changes to S3
- `download-terraform-from-s3.sh` - Download latest terraform files from S3

### What's in S3

- `*.tf` files - Infrastructure code (main.tf, variables.tf, outputs.tf, etc.)
- `*.tfvars` files - Environment configurations (staging, production)
- Helper scripts - Setup, upload, and download scripts

## CloudFlare Workers

The application uses CloudFlare Workers to route traffic between S3 (static assets) and ECS (backend API):

**Routing Rules**:
- `/api/*` → Backend (strips `/api` prefix before forwarding)
- `/oauth/*` → Backend (OAuth endpoints for authentication, including token refresh)
- Everything else → S3 (static frontend assets)

**Worker Files** (in `infrastructure/`):
- `cloudflare-worker-pension.js` - Production worker for `pension.tuleva.ee`
- `cloudflare-worker-staging.js` - Staging worker for `staging.tuleva.ee`

**Deployment**:
Workers are deployed manually via CloudFlare Dashboard (not automated in CI).

**Architecture**:
- Visitors access: `https://pension.tuleva.ee` (HTTPS via CloudFlare)
- CloudFlare Worker handles routing based on path
- Backend: `https://ecs-onboarding-service.tuleva.ee` (HTTPS)
- S3 Static Assets: `http://pension.tuleva.ee.s3-website.eu-central-1.amazonaws.com` (HTTP)

**Testing**:
```bash
# Test API routing (should reach backend)
curl -X POST https://pension.tuleva.ee/api/authenticate \
  -H "Content-Type: application/json" \
  -d '{"phoneNumber":"test","personalCode":"test","type":"MOBILE_ID"}'

# Test OAuth routing (should reach backend, not S3)
curl -X POST https://pension.tuleva.ee/oauth/refresh-token \
  -H "Content-Type: application/json" \
  -d '{"refresh_token":"test"}'

# Test static assets (should reach S3)
curl -I https://pension.tuleva.ee/
```

---

# Using AWS
## Athena for log search

Service logs are at `tuleva-papertrail Europe (Paris) eu-west-3`
which means, that you need to use `eu-west-3` Athena output S3 bucket.

Load Balancer logs are located at `logs.tuleva.ee` bucket.

Service log table example
```
CREATE EXTERNAL TABLE IF NOT EXISTS `s3papertraillogsdatabase`.`S3PaperTrailLogsTableTSV` (
  `ingestion_time` bigint,
  `request_date` string,
  `request_time` string,
  `log_id` bigint,
  `env` string,
  `originating_ip` string,
  `user_type` string,
  `log_level` string,
  `log_file` string,
  `message` string
)
PARTITIONED BY (`dt` string)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.lazy.LazySimpleSerDe'
WITH SERDEPROPERTIES ('field.delim' = '\t')
STORED AS INPUTFORMAT 'org.apache.hadoop.mapred.TextInputFormat' OUTPUTFORMAT 'org.apache.hadoop.hive.ql.io.HiveIgnoreKeyTextOutputFormat'
LOCATION 's3://tuleva-papertrail/logs/';
```

Then run `MSCK REPAIR TABLE S3PaperTrailLogsDatabase.s3papertraillogstabletsv;`
For partitioning.

And query `select * from s3papertraillogsdatabase.s3papertraillogstabletsv limit 10;`

## Adding VPN routes
For example, Pensionikeskus new IP-s
1. Allow new routes in `private-rounting` tables for [VPCs](https://eu-central-1.console.aws.amazon.com/vpcconsole/home?region=eu-central-1#vpcs:) 
2. Update `static routes` for [VPN](https://eu-central-1.console.aws.amazon.com/vpcconsole/home?region=eu-central-1#VpnConnections:)

## Configuring VPN Split Tunneling

To configure traffic routing through a VPN split tunnel:

1. Open **Client VPN endpoints** and select the relevant VPN.

2. Under **Route Table**, create a new route specifying the desired IP address with the designated subnet.

3. In **Authorization Rules**, add the desired IP and set the appropriate access level.

4. If you need to register the gateway IP with an external party and need to double-check VPN internet gateway IP
   1. use:
      ```bash
      dig ipv4.icanhazip.com
      ```
   2. And take note of the IPs for `icanhazip.com`. Add a new route and authorization rule similarly to steps 2 and 3 (currently done at ip `104.16.184.241`) and establish the gateway ip 
   3. Connect to VPN
   4. To check VPN internet gateway IP
      ```bash
       curl -H "Host: ipv4.icanhazip.com" http://104.16.184.241
      ```

# Updating dependencies
## Spring Boot
Update `io.hypersistence:hypersistence-utils-hibernate` version as well
