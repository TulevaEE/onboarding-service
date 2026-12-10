#!/usr/bin/env bash
# Moves `latest` and `ecs-latest` to the newest commit on master that has an image, and never
# backwards. Runs one at a time: GitHub replaces a waiting run with a newer arrival, which can be an
# older commit, so each run promotes master's newest image rather than its own commit.

set -euo pipefail

master=${1:?usage: tag-ecs-latest.sh <master ref>}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

commit_of_ecs_latest() {
  aws ecr describe-images --repository-name "$ECR_REPOSITORY" --image-ids imageTag=ecs-latest --output json |
    jq -r '[.imageDetails[0].imageTags[] | select(test("^[0-9a-f]{40}$"))][0] // empty'
}

has_image() {
  if aws ecr describe-images --repository-name "$ECR_REPOSITORY" --image-ids "imageTag=$1" \
    >/dev/null 2>"$work/errors"; then
    return 0
  fi
  if grep -q ImageNotFoundException "$work/errors"; then
    return 1
  fi
  cat "$work/errors" >&2
  exit 1
}

is_at_or_before() {
  [ -n "$2" ] && git cat-file -e "$2^{commit}" 2>/dev/null && git merge-base --is-ancestor "$1" "$2"
}

move_tags_to() {
  aws ecr batch-get-image --repository-name "$ECR_REPOSITORY" --image-ids "imageTag=$1" \
    --accepted-media-types application/vnd.docker.distribution.manifest.v2+json \
    application/vnd.oci.image.manifest.v1+json application/vnd.oci.image.index.v1+json \
    application/vnd.docker.distribution.manifest.list.v2+json --output json >"$work/image.json"
  if ! jq -e -j '.images[0].imageManifest' "$work/image.json" >"$work/manifest.json"; then
    echo "batch-get-image returned no manifest for $1:" >&2
    cat "$work/image.json" >&2
    exit 1
  fi
  media_type=$(jq -r '.images[0].imageManifestMediaType' "$work/image.json")
  for tag in latest ecs-latest; do
    if aws ecr put-image --repository-name "$ECR_REPOSITORY" --image-tag "$tag" \
      --image-manifest "file://$work/manifest.json" --image-manifest-media-type "$media_type" \
      >/dev/null 2>"$work/errors"; then
      echo "Moved $tag to $1"
    elif grep -q ImageAlreadyExistsException "$work/errors"; then
      echo "$tag was already on $1"
    else
      cat "$work/errors" >&2
      exit 1
    fi
  done
}

current=$(commit_of_ecs_latest)
echo "ecs-latest holds ${current:-an image without a commit tag}"
commits=$(git rev-list --first-parent --max-count=100 "$master")
for commit in $commits; do
  if is_at_or_before "$commit" "$current"; then
    echo "No commit on master after $current has an image yet: leaving ecs-latest"
    exit 0
  fi
  if has_image "$commit"; then
    move_tags_to "$commit"
    exit 0
  fi
  echo "$commit has no image yet"
done
echo "None of master's last 100 commits has an image or is at or before ecs-latest" >&2
exit 1
