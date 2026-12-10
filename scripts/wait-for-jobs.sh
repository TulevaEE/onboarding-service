#!/usr/bin/env bash
set -euo pipefail

jobs=$1
while true; do
  conclusions=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/jobs?filter=latest&per_page=100" \
    --jq "[.jobs[] | select($jobs) | .conclusion // \"running\"] | unique | join(\" \")" || true)
  case "$conclusions" in
    success) exit 0 ;;
    *failure* | *cancelled* | *timed_out* | *skipped*)
      echo "A job this one waits for did not pass: jobs=$jobs, conclusions=$conclusions"
      exit 1
      ;;
  esac
  sleep 5
done
