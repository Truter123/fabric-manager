#!/usr/bin/env bash
# PreToolUse hook: blocks writes to secrets, frozen files and committed tests.
# Claude Code:           allow = exit 0, block = "BLOCKED: ..." on stderr + exit 2.
# agy (guard.sh --agy):  allow = {"decision":"allow"}, block = {"decision":"deny","reason":...}, always exit 0.
# Any error inside this script blocks the write (fail-closed).
set -euo pipefail

PROTOCOL=claude
if [ "${1:-}" = "--agy" ]; then PROTOCOL=agy; fi

allow() {
  if [ "$PROTOCOL" = agy ]; then echo '{"decision":"allow"}'; fi
  exit 0
}

block() {
  if [ "$PROTOCOL" = agy ]; then
    # Built without jq, so this also works when jq is the thing that is missing.
    printf '{"decision":"deny","reason":"BLOCKED: %s"}\n' "$(printf '%s' "$1" | tr -d '"\\' | tr -d '[:cntrl:]')"
    exit 0
  fi
  echo "BLOCKED: $1" >&2
  exit 2
}

trap 'block "guard.sh failed (fail-closed)"' ERR

if ! command -v jq >/dev/null 2>&1; then
  block "guard.sh failed (fail-closed): jq is not installed"
fi

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck disable=SC1091
. "$HERE/lib.sh"
mark_baseline

input="$(cat)"
if printf '%s' "$input" | jq -e 'has("toolCall")' >/dev/null 2>&1; then
  PROTOCOL=agy
  path="$(printf '%s' "$input" | jq -r '.toolCall.args | (.Path // .TargetFile // .AbsolutePath // .FilePath // .path // empty)')"
else
  path="$(printf '%s' "$input" | jq -r '.tool_input.file_path // .tool_input.notebook_path // empty')"
fi

[ -n "$path" ] || allow

# The file is judged in the work tree it sits in: this one, or another worktree of the same repository.
wroot="$(work_root "$path")"
rel="$(rel_path "$path" "$wroot")"
if [ -n "$rel" ]; then subject="$rel"; else subject="$path"; fi

if printf '%s' "$subject" | grep -Eq "$SECRET_RE"; then
  block "$subject is a secret file, the agent never writes it."
fi

if [ -n "$rel" ]; then
  if printf '%s' "$rel" | grep -Eq "$FROZEN_RE" && in_commit HEAD "$rel" "$wroot"; then
    block "$rel is a committed file under a frozen path (applied migration or harness file). Add a new file instead, or ask the human."
  fi
  if printf '%s' "$rel" | grep -Eq "$TEST_RE" && in_commit HEAD "$rel" "$wroot" && [ "${ALLOW_TEST_EDITS:-}" != 1 ]; then
    block "$rel is a committed test and is frozen. Fix the production code. If the test contradicts the spec, stop and tell the human. Only the human can open tests, by starting the session as: ALLOW_TEST_EDITS=1 $PROTOCOL"
  fi
fi
allow
