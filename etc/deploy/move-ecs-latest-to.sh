#!/usr/bin/env bash
# Points `latest` and `ecs-latest` at the image of the given commit, keeping its manifest bytes so
# ECR treats the tags as the same image.

set -euo pipefail

commit=${1:?usage: move-ecs-latest-to.sh <commit>}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

aws ecr batch-get-image --repository-name "$ECR_REPOSITORY" --image-ids "imageTag=$commit" \
  --accepted-media-types application/vnd.docker.distribution.manifest.v2+json \
  application/vnd.oci.image.manifest.v1+json application/vnd.oci.image.index.v1+json \
  application/vnd.docker.distribution.manifest.list.v2+json --output json >"$work/image.json"
if ! jq -e -j '.images[0].imageManifest' "$work/image.json" >"$work/manifest.json"; then
  echo "batch-get-image returned no manifest for $commit:" >&2
  cat "$work/image.json" >&2
  exit 1
fi
media_type=$(jq -r '.images[0].imageManifestMediaType' "$work/image.json")
for tag in latest ecs-latest; do
  if aws ecr put-image --repository-name "$ECR_REPOSITORY" --image-tag "$tag" \
    --image-manifest "file://$work/manifest.json" --image-manifest-media-type "$media_type" \
    >/dev/null 2>"$work/errors"; then
    echo "Moved $tag to $commit"
  elif grep -q ImageAlreadyExistsException "$work/errors"; then
    echo "$tag was already on $commit"
  else
    cat "$work/errors" >&2
    exit 1
  fi
done
