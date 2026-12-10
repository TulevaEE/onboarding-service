#!/usr/bin/env bash
# Self-test for tag-ecs-latest.sh and roll-back-ecs-latest.sh against a throwaway master and a fake ECR. The fake keeps each
# image's manifest bytes, so a retag that alters them fails the same way ECR's digest check would.

set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SCRIPT="$HERE/tag-ecs-latest.sh"
ROLLBACK="$HERE/roll-back-ecs-latest.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

passed=0
failed=0

mkdir -p "$TMP/bin"
cat >"$TMP/bin/aws" <<'FAKE'
#!/usr/bin/env bash
set -euo pipefail
operation=$2
shift 2
while [ $# -gt 0 ]; do
  case $1 in
    --image-ids) image_tag=${2#imageTag=}; shift 2 ;;
    --image-tag) tag=$2; shift 2 ;;
    --image-manifest) manifest_file=${2#file://}; shift 2 ;;
    --accepted-media-types) shift; while [ $# -gt 0 ] && [ "${1#--}" = "$1" ]; do shift; done ;;
    *) shift 2 ;;
  esac
done
if [ "${image_tag:-${tag:-}}" = "${FAKE_ECR_FAILING_TAG:-}" ]; then
  echo "An error occurred (AccessDeniedException) when calling the operation" >&2
  exit 254
fi
digest_of() { echo "sha256:$(shasum -a 256 <"$1" | cut -d' ' -f1)"; }
case $operation in
  describe-images)
    if [ ! -f "$FAKE_ECR/tags/$image_tag" ]; then
      echo "An error occurred (ImageNotFoundException) when calling the DescribeImages operation" >&2
      exit 254
    fi
    digest=$(cat "$FAKE_ECR/tags/$image_tag")
    grep -lx "$digest" "$FAKE_ECR"/tags/* | xargs -n1 basename | jq -R . |
      jq -s --arg digest "$digest" '{imageDetails: [{imageDigest: $digest, imageTags: .}]}'
    ;;
  batch-get-image)
    if [ ! -f "$FAKE_ECR/tags/$image_tag" ]; then
      jq -n --arg tag "$image_tag" \
        '{images: [], failures: [{imageId: {imageTag: $tag}, failureCode: "ImageNotFound"}]}'
      exit 0
    fi
    digest=$(cat "$FAKE_ECR/tags/$image_tag")
    jq -n --rawfile manifest "$FAKE_ECR/manifests/$digest" \
      '{images: [{imageManifest: $manifest, imageManifestMediaType: "application/vnd.docker.distribution.manifest.v2+json"}]}'
    ;;
  put-image)
    digest=$(digest_of "$manifest_file")
    if [ ! -f "$FAKE_ECR/manifests/$digest" ]; then
      echo "An error occurred (InvalidParameterException) when calling the PutImage operation" >&2
      exit 254
    fi
    if [ "$(cat "$FAKE_ECR/tags/$tag" 2>/dev/null)" = "$digest" ]; then
      echo "An error occurred (ImageAlreadyExistsException) when calling the PutImage operation" >&2
      exit 254
    fi
    echo "$digest" >"$FAKE_ECR/tags/$tag"
    echo '{}'
    ;;
esac
FAKE
chmod +x "$TMP/bin/aws"

setup() {
  rm -rf "$TMP/repo" "$TMP/ecr"
  mkdir -p "$TMP/repo" "$TMP/ecr/tags" "$TMP/ecr/manifests"
  git -C "$TMP/repo" init --quiet --initial-branch=master
  for n in 1 2 3 4; do
    git -C "$TMP/repo" -c user.email=t@example.com -c user.name=Test \
      commit --quiet --allow-empty -m "c$n"
    commits[n]=$(git -C "$TMP/repo" rev-parse HEAD)
  done
  commits[5]=$(git -C "$TMP/repo" -c user.email=t@example.com -c user.name=Test \
    commit-tree -p "${commits[2]}" -m "off master" "$(git -C "$TMP/repo" rev-parse 'HEAD^{tree}')")
  command=("$SCRIPT" master)
}

commit() { echo "${commits[$1]}"; }

push_image() {
  local sha digest
  sha=$(commit "$1")
  printf '{\n  "schemaVersion": 2,\n  "commit": "%s"\n}\n' "$sha" >"$TMP/manifest"
  digest="sha256:$(shasum -a 256 <"$TMP/manifest" | cut -d' ' -f1)"
  cp "$TMP/manifest" "$TMP/ecr/manifests/$digest"
  echo "$digest" >"$TMP/ecr/tags/$sha"
}

point() { cp "$TMP/ecr/tags/$(commit "$2")" "$TMP/ecr/tags/$1"; }

holds() { cmp -s "$TMP/ecr/tags/$1" "$TMP/ecr/tags/$(commit "$2")"; }

run() {
  (cd "$TMP/repo" && PATH="$TMP/bin:$PATH" FAKE_ECR="$TMP/ecr" ECR_REPOSITORY=onboarding-service \
    "${command[@]}" >"$TMP/out" 2>&1)
}

# check <description> <succeeds|fails> <commit ecs-latest holds after> <commit latest holds after>
check() {
  local outcome=fails
  run && outcome=succeeds
  if [ "$outcome" = "$2" ] && holds ecs-latest "$3" && holds latest "$4"; then
    echo "PASS: $1"
    passed=$((passed + 1))
  else
    echo "FAIL: $1 (the run $outcome)"
    sed 's/^/  /' "$TMP/out"
    failed=$((failed + 1))
  fi
}

setup
push_image 1 && push_image 2 && push_image 3 && point ecs-latest 1 && point latest 1
check "moves ecs-latest and latest to master's newest commit with an image, past one still building" succeeds 3 3

setup
push_image 2 && push_image 3 && point ecs-latest 3 && point latest 3
check "an older commit's run arriving last leaves ecs-latest on the newer commit" succeeds 3 3

setup
push_image 1 && push_image 2 && push_image 3 && push_image 4 && point ecs-latest 1 && point latest 1
check "a run promotes a newer commit whose own tagging was cancelled while it waited" succeeds 4 4

setup
push_image 3 && point ecs-latest 3 && point latest 3
echo "sha256:orphan" >"$TMP/ecr/tags/0123456789abcdef0123456789abcdef01234567"
cp "$TMP/ecr/tags/0123456789abcdef0123456789abcdef01234567" "$TMP/ecr/tags/ecs-latest"
check "ecs-latest on a commit master no longer has moves to master's newest image" succeeds 3 3

setup
push_image 2 && push_image 3 && push_image 4 && point ecs-latest 4 && point latest 4
git -C "$TMP/repo" update-ref refs/heads/master "$(commit 3)"
check "a master rewound below ecs-latest does not move it back" succeeds 4 4

setup
push_image 1 && push_image 2 && point ecs-latest 1 && point latest 2
check "a rerun finishes a move that stopped between latest and ecs-latest" succeeds 2 2

setup
push_image 1 && push_image 2 && point ecs-latest 1 && point latest 1
FAKE_ECR_FAILING_TAG=ecs-latest check "a registry error reading ecs-latest fails the run and moves nothing" fails 1 1

setup
push_image 1 && push_image 3 && push_image 4 && point ecs-latest 1 && point latest 1
FAKE_ECR_FAILING_TAG=$(commit 4) check "a registry error looking up a newer commit fails the run rather than passing over it" fails 1 1

setup
push_image 1 && push_image 2 && push_image 3 && point ecs-latest 3 && point latest 3
command=("$ROLLBACK" "$(commit 1)")
check "a rollback moves ecs-latest and latest back to an earlier master commit's image" succeeds 1 1

setup
push_image 2 && push_image 3 && push_image 5 && point ecs-latest 3 && point latest 3
command=("$ROLLBACK" "$(commit 5)")
check "a rollback to a commit that is not on master moves nothing" fails 3 3

setup
push_image 2 && push_image 3 && point ecs-latest 3 && point latest 3
command=("$ROLLBACK" "$(commit 2 | cut -c1-9)")
check "a rollback to an abbreviated commit moves nothing" fails 3 3

setup
push_image 3 && point ecs-latest 3 && point latest 3
command=("$ROLLBACK" "$(commit 2)")
check "a rollback to a commit without an image fails and moves nothing" fails 3 3

echo
echo "$passed passed, $failed failed"
[ "$failed" -eq 0 ]
