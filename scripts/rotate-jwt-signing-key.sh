#!/usr/bin/env bash
# Rotates the key onboarding-service signs user and service JWTs with, which
# epis-service trusts, to EC P-384 (ES384) without logging anyone out.
#
# Both services verify with every certificate in their keystore/truststore,
# so the phases below can each be deployed on their own:
#
#   inspect         show the key type of every entry in both secrets
#   trust-next      generate a P-384 key as "jwt-next" in onboarding-service's
#                   keystore and add its certificate to epis-service's
#                   truststore, then redeploy epis-service and onboarding-service
#   sign-with-next  rename "jwt" to "jwt-previous" and "jwt-next" to "jwt" in
#                   onboarding-service's keystore, then redeploy onboarding-service
#   drop-previous   at least 4 hours later (refresh token lifetime), remove
#                   "jwt-previous" and leave epis-service trusting only the new key
#
# Run trust-next only once both services run the code that verifies with every
# certificate in the store, and run each phase on staging first. A phase stops
# when ECS rolls a deployment back; fix the cause and rerun the redeploy only.
#
# Needs a JDK (keytool) and AWS credentials that may read and write the
# secrets: run it as an administrator, not as a role that is denied
# secretsmanager:GetSecretValue. The previous secret values stay available as
# AWSPREVIOUS for a rollback.
#
# Usage: scripts/rotate-jwt-signing-key.sh <staging|production> <phase>
set -euo pipefail

ENVIRONMENT="${1:?environment: staging or production}"
PHASE="${2:?phase: inspect, trust-next, sign-with-next or drop-previous}"
REGION=eu-central-1
case "$ENVIRONMENT" in staging | production) ;; *) echo "Unknown environment: $ENVIRONMENT" >&2; exit 2 ;; esac

KEYSTORE_SECRET="onboarding-service/$ENVIRONMENT/jwt-keystore.p12"
KEYSTORE_PASSWORD_SECRET="onboarding-service/$ENVIRONMENT/jwt-keystore-password"
TRUSTSTORE_SECRET="epis-service/$ENVIRONMENT/jwt-truststore.p12"
TRUSTSTORE_PASSWORD_SECRET="epis-service/$ENVIRONMENT/jwt-truststore-password"
DNAME="CN=jwt, OU=IT, O=Tuleva, L=Tallinn, ST=Harjumaa, C=EE"

WORK_DIR="$(mktemp -d)"
chmod 700 "$WORK_DIR"
trap 'rm -rf "$WORK_DIR"' EXIT
KEYSTORE="$WORK_DIR/jwt-keystore.p12"
TRUSTSTORE="$WORK_DIR/jwt-truststore.p12"

secret_string() {
  aws secretsmanager get-secret-value --region "$REGION" --secret-id "$1" --query SecretString --output text
}

put_p12() {
  aws secretsmanager put-secret-value --region "$REGION" --secret-id "$1" \
    --secret-string "$(base64 <"$2" | tr -d '\n')" --query VersionId --output text >/dev/null
  echo "Updated secret $1"
}

redeploy() {
  local cluster="$1-cluster" service="$1-$ENVIRONMENT" deployment state
  echo "Redeploying $service..."
  deployment="$(aws ecs update-service --region "$REGION" --cluster "$cluster" --service "$service" \
    --force-new-deployment --query "service.deployments[?status=='PRIMARY'] | [0].id" --output text)"
  for _ in $(seq 1 120); do
    state="$(aws ecs describe-services --region "$REGION" --cluster "$cluster" --services "$service" \
      --query "services[0].deployments[?id=='$deployment'] | [0].rolloutState" --output text)"
    case "$state" in
      COMPLETED)
        echo "$service rolled out ($deployment)"
        return 0
        ;;
      IN_PROGRESS) sleep 15 ;;
      *)
        echo "$service deployment $deployment ended as '$state': ECS rolled back, stop here" >&2
        exit 1
        ;;
    esac
  done
  echo "$service deployment $deployment did not finish in 30 minutes, stop here" >&2
  exit 1
}

has_alias() {
  keytool -list -keystore "$1" -storetype PKCS12 -storepass "$2" -alias "$3" >/dev/null 2>&1
}

describe() {
  keytool -list -v -keystore "$1" -storetype PKCS12 -storepass "$2" |
    grep -E '^Alias name|^Entry type|Subject Public Key Algorithm|^Valid from'
}

KEYSTORE_PASSWORD="$(secret_string "$KEYSTORE_PASSWORD_SECRET")"
TRUSTSTORE_PASSWORD="$(secret_string "$TRUSTSTORE_PASSWORD_SECRET")"
secret_string "$KEYSTORE_SECRET" | base64 -d >"$KEYSTORE"
secret_string "$TRUSTSTORE_SECRET" | base64 -d >"$TRUSTSTORE"

case "$PHASE" in
  inspect)
    echo "== onboarding-service keystore ($KEYSTORE_SECRET)"
    describe "$KEYSTORE" "$KEYSTORE_PASSWORD"
    echo "== epis-service truststore ($TRUSTSTORE_SECRET)"
    describe "$TRUSTSTORE" "$TRUSTSTORE_PASSWORD"
    ;;

  trust-next)
    if has_alias "$KEYSTORE" "$KEYSTORE_PASSWORD" jwt-next; then
      echo "jwt-next already exists: run sign-with-next, or remove it first" >&2
      exit 1
    fi
    keytool -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 \
      -storepass "$KEYSTORE_PASSWORD" -keypass "$KEYSTORE_PASSWORD" \
      -alias jwt-next -keyalg EC -groupname secp384r1 -sigalg SHA384withECDSA \
      -validity 3650 -dname "$DNAME"
    keytool -exportcert -keystore "$KEYSTORE" -storetype PKCS12 -storepass "$KEYSTORE_PASSWORD" \
      -alias jwt-next -rfc -file "$WORK_DIR/jwt-next.pem"
    keytool -importcert -noprompt -keystore "$TRUSTSTORE" -storetype PKCS12 \
      -storepass "$TRUSTSTORE_PASSWORD" -alias jwt-next -file "$WORK_DIR/jwt-next.pem"
    put_p12 "$TRUSTSTORE_SECRET" "$TRUSTSTORE"
    put_p12 "$KEYSTORE_SECRET" "$KEYSTORE"
    redeploy epis-service
    redeploy onboarding-service
    ;;

  sign-with-next)
    if ! has_alias "$KEYSTORE" "$KEYSTORE_PASSWORD" jwt-next; then
      echo "No jwt-next in the keystore: run trust-next first" >&2
      exit 1
    fi
    if ! has_alias "$TRUSTSTORE" "$TRUSTSTORE_PASSWORD" jwt-next; then
      echo "epis-service does not trust jwt-next yet: run trust-next first" >&2
      exit 1
    fi
    keytool -changealias -keystore "$KEYSTORE" -storetype PKCS12 -storepass "$KEYSTORE_PASSWORD" \
      -keypass "$KEYSTORE_PASSWORD" -alias jwt -destalias jwt-previous
    keytool -changealias -keystore "$KEYSTORE" -storetype PKCS12 -storepass "$KEYSTORE_PASSWORD" \
      -keypass "$KEYSTORE_PASSWORD" -alias jwt-next -destalias jwt
    put_p12 "$KEYSTORE_SECRET" "$KEYSTORE"
    redeploy onboarding-service
    ;;

  drop-previous)
    if has_alias "$KEYSTORE" "$KEYSTORE_PASSWORD" jwt-next; then
      echo "jwt-next is still waiting: run sign-with-next first" >&2
      exit 1
    fi
    if has_alias "$KEYSTORE" "$KEYSTORE_PASSWORD" jwt-previous; then
      keytool -delete -keystore "$KEYSTORE" -storetype PKCS12 -storepass "$KEYSTORE_PASSWORD" -alias jwt-previous
    fi
    keytool -exportcert -keystore "$KEYSTORE" -storetype PKCS12 -storepass "$KEYSTORE_PASSWORD" \
      -alias jwt -rfc -file "$WORK_DIR/jwt.pem"
    rm "$TRUSTSTORE"
    keytool -importcert -noprompt -keystore "$TRUSTSTORE" -storetype PKCS12 \
      -storepass "$TRUSTSTORE_PASSWORD" -alias jwt -file "$WORK_DIR/jwt.pem"
    put_p12 "$KEYSTORE_SECRET" "$KEYSTORE"
    put_p12 "$TRUSTSTORE_SECRET" "$TRUSTSTORE"
    redeploy onboarding-service
    redeploy epis-service
    ;;

  *)
    echo "Unknown phase: $PHASE" >&2
    exit 2
    ;;
esac
