#!/usr/bin/env bash
# Independent review of the current change by a fresh model session.
# Usage: review.sh [--reviewer claude|agy] [--base <ref>] [--dry-run] [spec-file]
set -u

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck disable=SC1091
. "$HERE/lib.sh" || exit 1

reviewer=""
base=""
dry=0
spec=""
while [ $# -gt 0 ]; do
  case "$1" in
    --reviewer) [ $# -ge 2 ] || { echo "review: --reviewer needs a value" >&2; exit 64; }; reviewer="$2"; shift 2 ;;
    --base)     [ $# -ge 2 ] || { echo "review: --base needs a value" >&2; exit 64; }; base="$2"; shift 2 ;;
    --dry-run)  dry=1; shift ;;
    -*)         echo "review: unknown option: $1" >&2; exit 64 ;;
    *)          spec="$1"; shift ;;
  esac
done

[ -n "$reviewer" ] || reviewer="${REVIEWER:-claude}"
case "$reviewer" in
  claude|agy) ;;
  *) echo "review: unknown reviewer: $reviewer (use claude or agy)" >&2; exit 64 ;;
esac

if [ -n "$spec" ] && [ ! -f "$spec" ]; then
  echo "review: spec file not found: $spec" >&2
  exit 64
fi
if [ -n "$spec" ]; then
  spec="$(cd "$(dirname "$spec")" && pwd -P)/$(basename "$spec")"
fi

root="$(agent_root)" || { echo "review: not inside a git work tree" >&2; exit 1; }
cd "$root" || exit 1

if [ -z "$base" ]; then
  if git rev-parse -q --verify HEAD >/dev/null 2>&1; then
    base=HEAD
  else
    base=4b825dc642cb6eb9a060e54bf8d69288fbee4904
  fi
fi

# The snapshot holds new, untracked files too. The real index is not touched.
tree="$(tree_hash)" || { echo "review: cannot compute the working tree" >&2; exit 1; }

logdir="$(dirname "$root/${LOG:-target/agent-verify.log}")"
mkdir -p "$logdir"
excl=()
logrel="$(dirname "${LOG:-target/agent-verify.log}")"
[ "$logrel" = "." ] || excl=(":(exclude)$logrel")
diff_file="$logdir/agent-review.diff"
out_file="$logdir/agent-review.md"

plain="$diff_file.plain"
git diff --no-color --no-ext-diff "$base" "$tree" -- . ${excl[@]+"${excl[@]}"} > "$plain" || { rm -f "$plain"; echo "review: git diff failed" >&2; exit 1; }
if [ ! -s "$plain" ]; then
  rm -f "$plain" "$diff_file"
  echo "No changes to review."
  exit 0
fi
# Every code line of the diff gets the line number it has in the changed file. A reviewer that
# must count lines, or that opens a plain diff file, cites the wrong place in your file.
awk '
  /^diff --git / { hunk = 0; print; next }
  /^@@ /         { n = $0; sub(/^@@ -[0-9,]* \+/, "", n); sub(/[^0-9].*$/, "", n); ln = n + 0; hunk = 1; print; next }
  !hunk || /^\\/ { print; next }
  /^-/           { print "      " $0; next }
                 { printf "%5d %s\n", ln++, $0 }
' "$plain" > "$diff_file" || { rm -f "$plain"; echo "review: cannot number the diff" >&2; exit 1; }
rm -f "$plain"

bytes="$(wc -c < "$diff_file" | tr -d ' ')"
if [ "$bytes" -gt 204800 ]; then
  echo "WARNING: large diff ($(( bytes / 1024 )) KB). A review per module finds more."
fi

intro="You are an independent code reviewer. You did not write this code."
rules="Report ONLY: (1) logic errors, (2) missing edge cases, (3) silent behaviour changes or broken invariants, (4) shortcuts taken to satisfy tests: hard-coded values, stubs, weakened or skipped assertions.
For each finding give file:line, the line of code itself, why it is wrong, and a test that would fail. Ignore style and formatting.
Every code line of the diff starts with its line number in the changed file; removed lines have none. Use that number in file:line.
If you find nothing critical, answer exactly: LGTM. Do not modify any file."

# The spec and the diff travel inside the message, so the prompt names no path on your disk.
where="The diff is part of this message, after the line --- DIFF ---."
payload="--- DIFF ---
$(cat "$diff_file")"
if [ -n "$spec" ]; then
  where="$where The spec comes before it, after the line --- SPEC ---: read the spec first."
  payload="--- SPEC ---
$(cat "$spec")

$payload"
fi

if [ "$reviewer" = claude ]; then
  # Claude gets the spec and the diff on stdin: a command-line argument has a size limit.
  prompt="$intro $where
$rules"
  bin="${AGENT_CLAUDE:-claude}"
  args=(-p "$prompt" --permission-mode plan)
  shown="$bin -p \"<prompt>\" --permission-mode plan"
  if [ -n "${REVIEW_MODEL:-}" ]; then
    args=("${args[@]}" --model "$REVIEW_MODEL")
    shown="$shown --model $REVIEW_MODEL"
  fi
  shown="$shown < spec-and-diff"
else
  # agy gets the whole message as one argument.
  if [ "$bytes" -gt 100000 ]; then
    echo "review: the diff is too large for agy ($(( bytes / 1024 )) KB). Narrow it with --base, or use the claude reviewer." >&2
    exit 65
  fi
  # Without the "no tool" sentence agy asks for a shell command, gets denied and returns nothing.
  prompt="$intro $where Do not use any tool and do not run any command: everything you need is in this message. Answer with text only.
$rules"
  bin="${AGENT_AGY:-agy}"
  args=(--sandbox --mode plan --print-timeout=300s -p "$prompt

$payload")
  shown="$bin --sandbox --mode plan --print-timeout=300s -p \"<prompt, spec and diff>\""
  if [ -n "${AGY_MODEL:-}" ]; then
    args=("${args[@]}" --model "$AGY_MODEL")
    shown="$shown --model $AGY_MODEL"
  fi
fi

if [ "$dry" = 1 ]; then
  echo "Reviewer command: $shown"
  echo "Diff file: $diff_file"
  echo "Changed files:"
  git diff --name-status "$base" "$tree" -- . ${excl[@]+"${excl[@]}"}
  echo "Prompt:"
  printf '%s\n' "$prompt"
  echo "<the spec, if given, and the diff follow here: $bytes bytes>"
  exit 0
fi

raw="$out_file.raw"
if [ "$reviewer" = claude ]; then
  printf '%s\n' "$payload" | "$bin" "${args[@]}" > "$raw"
  code=${PIPESTATUS[1]}
else
  "$bin" "${args[@]}" > "$raw"
  code=$?
fi

if [ "$reviewer" = agy ]; then
  # Sources come back as very long vertexaisearch redirect links; drop them.
  sed -E -e 's/\(https:\/\/vertexaisearch[^)]*\)?//g' \
         -e 's#https://vertexaisearch[^ )>]*##g' "$raw" > "$out_file"
else
  cp "$raw" "$out_file"
fi
rm -f "$raw"

# An empty answer is a failed review, also when the tool says exit 0.
if ! grep -q '[^[:space:]]' "$out_file"; then
  echo "review: the reviewer returned no text (exit $code). Nothing was reviewed." >&2
  [ "$code" -ne 0 ] || code=1
  exit "$code"
fi
cat "$out_file"
exit "$code"
