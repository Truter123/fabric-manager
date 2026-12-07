#!/usr/bin/env bash
# Agent harness: the gate. Runs when the agent wants to end its turn.
#   gate.sh --mark [--agy]            take the baseline at the start of a turn
#   gate.sh --stop [--agy]            check the turn (reads one JSON object on stdin)
#   gate.sh --ci --base <ref>         stateless check of a branch for CI
# The gate fails open: an internal error allows the stop.

MODE=""
AGY=0
BASE=""
while [ $# -gt 0 ]; do
  case "$1" in
    --mark) MODE=mark ;;
    --stop) MODE=stop ;;
    --ci) MODE=ci ;;
    --agy) AGY=1 ;;
    --base) shift; BASE="${1:-}" ;;
    *) ;;
  esac
  shift
done

SELF="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck disable=SC1091
if ! . "$SELF/lib.sh"; then
  if [ "$MODE" = "ci" ]; then exit 1; fi
  if [ "$AGY" = 1 ]; then
    if [ "$MODE" = "stop" ]; then printf '{"decision":"stop"}\n'; else printf '{}\n'; fi
  fi
  exit 0
fi

have_jq() { command -v jq >/dev/null 2>&1; }

# finish_allow [warning]
finish_allow() {
  if [ "$AGY" = 1 ]; then
    if [ -n "${1:-}" ] && have_jq; then
      jq -nc --arg r "$1" '{decision:"stop",reason:$r}'
    else
      printf '{"decision":"stop"}\n'
    fi
  else
    if [ -n "${1:-}" ] && have_jq; then
      jq -nc --arg t "$1" '{systemMessage:$t}'
    fi
  fi
  exit 0
}

# finish_block <message>
finish_block() {
  if [ "$AGY" = 1 ]; then
    if have_jq; then
      jq -nc --arg r "$1" '{decision:"continue",reason:$r}'
    else
      printf '{"decision":"continue","reason":"GATE: the turn cannot end yet. Check the build and the frozen files."}\n'
    fi
    exit 0
  fi
  printf '%s\n' "$1" >&2
  exit 2
}

# skip_line <repo> <from> <to> <path>: first added line with a skip marker, trimmed, max 120 chars
skip_line() {
  git -C "$1" diff -U0 --no-renames "$2" "$3" -- "$4" 2>/dev/null \
    | grep -E '^\+' | grep -Ev '^\+\+\+' | sed -E 's/^\+//' \
    | grep -E "$SKIP_RE" | head -n 1 \
    | sed -E 's/^[[:space:]]+//; s/[[:space:]]+$//' | cut -c1-120
}

# stamp_ok <tree> <from>: the green stamp is for <tree> and covered <from> (or everything)
stamp_ok() {
  local g="$sd/green" l2
  [ -f "$g" ] || return 1
  [ "$(sed -n 1p "$g")" = "$1" ] || return 1
  l2="$(sed -n 2p "$g")"
  [ "$l2" = "$2" ] || [ "$l2" = "full" ]
}

VIOL=""
add_v() { VIOL="${VIOL}${VIOL:+
}$1"; }

# ---------------------------------------------------------------- mark
if [ "$MODE" = "mark" ]; then
  mark_baseline
  if [ "$AGY" = 1 ]; then printf '{}\n'; fi
  exit 0
fi

# ---------------------------------------------------------------- ci
if [ "$MODE" = "ci" ]; then
  if [ -z "$BASE" ]; then
    echo "agent-gate: --ci needs --base <ref>" >&2
    exit 1
  fi
  root="$(agent_root)" || { echo "agent-gate: not inside a git repository" >&2; exit 1; }
  mb="$(git -C "$root" merge-base "$BASE" HEAD 2>/dev/null)" || {
    echo "agent-gate: cannot find a merge base between $BASE and HEAD" >&2
    exit 1
  }
  tmp="$(mktemp)" || { echo "agent-gate: cannot create a temp file" >&2; exit 1; }
  if ! git -C "$root" diff --name-status --no-renames -z "$mb" HEAD > "$tmp" 2>/dev/null; then
    rm -f "$tmp"
    echo "agent-gate: git diff failed" >&2
    exit 1
  fi
  errors=0
  warnings=0
  while IFS= read -r -d '' st && IFS= read -r -d '' p; do
    case "$st" in
      M|D|T)
        if [[ $p =~ $FROZEN_RE ]] && in_commit "$mb" "$p"; then
          echo "ERROR frozen file changed: $p"
          errors=$((errors + 1))
        fi
        if [[ $p =~ $TEST_RE ]] && in_commit "$mb" "$p"; then
          echo "WARNING committed test changed: $p (check that no assertion got weaker)"
          warnings=$((warnings + 1))
        fi
        ;;
    esac
    case "$st" in
      A|M)
        if [[ $p =~ $TEST_RE ]]; then
          line="$(skip_line "$root" "$mb" HEAD "$p")"
          if [ -n "$line" ]; then
            echo "ERROR new skip marker in $p: $line"
            errors=$((errors + 1))
          fi
        fi
        ;;
    esac
  done < "$tmp"
  rm -f "$tmp"
  echo "agent-gate: $errors errors, $warnings warnings"
  [ "$errors" -eq 0 ]
  exit $?
fi

# ---------------------------------------------------------------- stop
if [ "$MODE" != "stop" ]; then
  echo "usage: gate.sh --mark [--agy] | --stop [--agy] | --ci --base <ref>" >&2
  exit 0
fi

input="$(cat 2>/dev/null)" || input=""

root="$(agent_root)" || finish_allow
sd="$(state_dir)" || finish_allow
[ -f "$sd/baseline" ] || finish_allow

# Is this a second stop of the same turn? Claude Code says so with stop_hook_active.
# agy 1.5.25 counts the stops of a turn in executionNum: 0 is the first one.
active=false
if have_jq; then
  a="$(printf '%s' "$input" | jq -r '(.stop_hook_active == true) or (.continuationActive == true) or ((.executionNum // 0) > 0)' 2>/dev/null)" || a=""
  [ "$a" = "true" ] && active=true
fi

if [ "$active" != "true" ]; then
  echo 0 > "$sd/red_count"
  rm -f "$sd/reported"
fi

cur="$(tree_hash)" || { log_gate "error tree_hash failed"; finish_allow; }
base_tree="$(sed -n 1p "$sd/baseline")"
base_head="$(sed -n 2p "$sd/baseline")"
[ -n "$base_tree" ] || { log_gate "error empty baseline"; rm -f "$sd/baseline"; finish_allow; }

red_l1=""
red_l2=""
if [ -f "$sd/red" ]; then
  red_l1="$(sed -n 1p "$sd/red")"
  red_l2="$(sed -n 2p "$sd/red")"
fi

if [ "$cur" = "$base_tree" ]; then
  rm -f "$sd/baseline"
  if [ -f "$sd/red" ] && [ "$red_l1" = "$cur" ]; then
    if stamp_ok "$cur" "$red_l2"; then
      rm -f "$sd/red"
      log_gate "unchanged"
      finish_allow
    fi
    log_gate "unchanged-red"
    finish_allow "GATE: the working tree is still red (unchanged since the last gate run)."
  fi
  log_gate "unchanged"
  finish_allow
fi

# the build check starts from the first baseline of an open red state
from="$base_tree"
if [ -n "$red_l2" ] && git -C "$root" cat-file -e "${red_l2}^{tree}" 2>/dev/null; then
  from="$red_l2"
fi

# give_up: let the turn end, tell the human, remember the red state (uses VIOL)
give_up() {
  local first="$base_tree"
  [ -n "$red_l2" ] && first="$red_l2"
  printf '%s\n%s\n' "$cur" "$first" > "$sd/red"
  rm -f "$sd/baseline" "$sd/reported" "$sd/last"
  echo 0 > "$sd/red_count"
  log_gate "give-up"
  finish_allow "GATE: the turn ended with open problems (the agent did not fix them):
$(printf '%s\n' "$VIOL" | head -n 15)
Full build log: $root/$LOG"
}

# The agent stops again on the tree that was just blocked: same tree, same verdict, no second build.
reported=""
[ -f "$sd/reported" ] && reported="$(cat "$sd/reported")"
if [ "$reported" = "$cur" ] && [ -s "$sd/last" ]; then
  VIOL="$(cat "$sd/last")"
  give_up
fi

tmp="$(mktemp)" || { log_gate "error mktemp failed"; finish_allow; }
if ! git -C "$root" diff --name-status --no-renames -z "$base_tree" "$cur" > "$tmp" 2>/dev/null; then
  rm -f "$tmp"
  rm -f "$sd/baseline"
  log_gate "error git diff failed"
  finish_allow
fi

need_build=0
bd="${BUILD_DIR:-.}"
bd="${bd#./}"
bd="${bd%/}"
[ -n "$bd" ] || bd=.
while IFS= read -r -d '' st && IFS= read -r -d '' p; do
  in_base=0
  if [ -n "$base_head" ] && in_commit "$base_head" "$p"; then in_base=1; fi
  is_test=0
  if [[ $p =~ $TEST_RE ]]; then is_test=1; fi
  case "$st" in
    M|D|T)
      if [ "$is_test" = 1 ] && [ "$in_base" = 1 ] && [ "${ALLOW_TEST_EDITS:-0}" != 1 ]; then
        add_v "frozen test changed: $p"
      fi
      if [[ $p =~ $FROZEN_RE ]] && [ "$in_base" = 1 ]; then
        add_v "frozen file changed: $p"
      fi
      ;;
  esac
  case "$st" in
    A|M)
      if [ "$is_test" = 1 ]; then
        line="$(skip_line "$root" "$base_tree" "$cur" "$p")"
        if [ -n "$line" ]; then
          add_v "new skip marker in $p: $line"
        fi
      fi
      ;;
  esac
  # monorepo: only the build folder needs a backend build
  if [ "$is_test" = 0 ] && [[ $p =~ $CODE_RE ]]; then
    if [ "$bd" = . ]; then need_build=1; else case "$p" in "$bd"/*) need_build=1 ;; esac; fi
  fi
done < "$tmp"
rm -f "$tmp"

build_passed=0
if [ -z "$VIOL" ]; then
  if [ "$need_build" = 1 ]; then
    if stamp_ok "$cur" "$from"; then
      build_passed=1
      log_gate "green-cached"
    else
      verify="${AGENT_VERIFY:-$AGENT_HOME/verify.sh}"
      t0=$SECONDS
      if command -v timeout >/dev/null 2>&1; then
        timeout "$QUICK_TIMEOUT" "$verify" --gate "$from" > "$sd/verify.out" 2>&1
      else
        "$verify" --gate "$from" > "$sd/verify.out" 2>&1
      fi
      rc=$?
      took=$((SECONDS - t0))
      if [ "$rc" -eq 0 ]; then
        build_passed=1
        printf '%s\n%s\n' "$cur" "$from" > "$sd/green"
        log_gate "green"
      else
        # GNU timeout ends with 124. busybox timeout ends with the signal's code (143).
        if [ "$rc" -eq 124 ] || { [ "$rc" -ge 128 ] && [ "$took" -ge "$QUICK_TIMEOUT" ]; }; then
          add_v "quick check ran longer than ${QUICK_TIMEOUT}s"
        else
          add_v "verify failed (exit $rc)"
        fi
        add_v "$(tail -n 40 "$sd/verify.out" 2>/dev/null)"
      fi
    fi
  else
    log_gate "no-build"
  fi
fi

if [ -z "$VIOL" ]; then
  rm -f "$sd/baseline" "$sd/reported" "$sd/last"
  if [ "$build_passed" = 1 ]; then rm -f "$sd/red"; fi
  echo 0 > "$sd/red_count"
  finish_allow
fi

count="$(cat "$sd/red_count" 2>/dev/null)"
case "$count" in ''|*[!0-9]*) count=0 ;; esac

if [ "$reported" = "$cur" ] || [ "$count" -ge "$MAX_RED" ]; then
  give_up
fi

printf '%s\n' "$cur" > "$sd/reported"
printf '%s\n' "$VIOL" > "$sd/last"
echo $((count + 1)) > "$sd/red_count"
log_gate "block"
finish_block "GATE: the turn cannot end yet.
$VIOL
Fix these. Restore only what you changed yourself.
If a problem is not yours or you cannot fix it, say exactly why and stop: the human will see this report."
