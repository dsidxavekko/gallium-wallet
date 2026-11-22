#!/bin/bash
# Switches where CI runs: the self-hosted Arch laptop or GitHub-hosted ubuntu-latest.
# ci.yml reads the repository variable CI_RUNS_ON (unset → the laptop). Needs `gh` logged in.
#
#   ./ci-switch.sh status   — де зараз CI і чи онлайн ноутбук
#   ./ci-switch.sh local    — ноутбук (безкоштовно, повільніше)
#   ./ci-switch.sh cloud    — ubuntu-latest (швидко, витрачає хвилини)
#   ./ci-switch.sh auto     — local, якщо runner онлайн, інакше cloud
set -euo pipefail

REPO=${CI_REPO:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}
LOCAL='["self-hosted","arch","android"]'
CLOUD='"ubuntu-latest"'

current() { gh variable get CI_RUNS_ON -R "$REPO" 2>/dev/null || echo "$LOCAL (за замовчуванням)"; }
online()  { gh api "repos/$REPO/actions/runners" --jq '[.runners[] | select(.status=="online")] | length'; }

set_to() {
  gh variable set CI_RUNS_ON -R "$REPO" --body "$1"
  echo "CI_RUNS_ON = $1"
}

case ${1:-status} in
  local) set_to "$LOCAL"
         [[ $(online) -gt 0 ]] || echo "⚠ Runner зараз офлайн — job'и чекатимуть у черзі (до 24 год)" ;;
  cloud) set_to "$CLOUD"
         echo "⚠ Витрачає хвилини / гроші. Повернути: $0 local" ;;
  auto)  if [[ $(online) -gt 0 ]]; then set_to "$LOCAL"; else set_to "$CLOUD"; fi ;;
  status)
    echo "Репо:     $REPO"
    echo "CI на:    $(current)"
    gh api "repos/$REPO/actions/runners" \
      --jq '.runners[] | "Runner:   \(.name) — \(.status)\(if .busy then ", зайнятий" else "" end)"'
    queued=$(gh run list -R "$REPO" --status queued --json databaseId --jq length)
    [[ $queued -eq 0 ]] || echo "У черзі: $queued запуск(ів)" ;;
  *) echo "Використання: $0 {status|local|cloud|auto}"; exit 1 ;;
esac
