#!/usr/bin/env bash
set -euo pipefail

service=$1

commit=$(aws ecr describe-images --repository-name "$ECR_REPOSITORY" --image-ids imageTag=ecs-latest \
  --output json | jq -r '[.imageDetails[0].imageTags[] | select(test("^[0-9a-f]{40}$"))][0] // empty')
if [ -z "$commit" ]; then
  echo "ecs-latest carries no commit tag, so it was not set by tag-ecs-latest: deploying nothing" >&2
  exit 1
fi
echo "Deploying $service from ecs-latest, which holds commit $commit"
echo "commit=$commit" >>"$GITHUB_OUTPUT"

deployment_id=$(aws ecs update-service --cluster "$ECS_CLUSTER" --service "$service" \
  --force-new-deployment --query "service.deployments[?status=='PRIMARY'] | [0].id" --output text)

if [ -z "$deployment_id" ] || [ "$deployment_id" = None ]; then
  echo "Could not determine the new deployment id from the update-service response" >&2
  exit 1
fi

echo "Waiting for deployment $deployment_id to complete"
for check in $(seq 1 120); do
  sleep 15
  state=$(aws ecs describe-services --cluster "$ECS_CLUSTER" --services "$service" \
    --query "services[0].deployments[?id=='$deployment_id'] | [0].rolloutState" --output text)
  echo "Deployment state: $state (check $check/120)"

  if [ "$state" = COMPLETED ]; then
    echo "$service deployment $deployment_id completed"
    exit 0
  fi

  if [ "$state" = FAILED ] || [ "$state" = None ] || [ -z "$state" ]; then
    echo "Deployment $deployment_id failed, ECS rolled back to the previous version. Recent service events:" >&2
    aws ecs describe-services --cluster "$ECS_CLUSTER" --services "$service" \
      --query 'services[0].events[:10].[createdAt, message]' --output text
    exit 1
  fi
done

echo "Timed out waiting for deployment $deployment_id to complete" >&2
exit 1
