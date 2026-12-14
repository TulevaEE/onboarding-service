#!/usr/bin/env bash
# Moves `latest` and `ecs-latest` back to an earlier master commit's image. tag-ecs-latest moves
# them forward again whenever it next runs on master, after a new push or a re-run, so a rollback
# lasts until the fix or revert lands.

set -euo pipefail

commit=${1:?usage: roll-back-ecs-latest.sh <master commit>}
if ! [[ $commit =~ ^[0-9a-f]{40}$ ]]; then
  echo "Give the commit's full 40-character SHA: commit=$commit" >&2
  exit 1
fi
if ! git merge-base --is-ancestor "$commit" HEAD 2>/dev/null; then
  echo "The commit is not on master: commit=$commit" >&2
  exit 1
fi
"$(dirname "$0")/move-ecs-latest-to.sh" "$commit"
