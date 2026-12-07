# Agent harness: shared functions. Sourced by every script, never run.

AGENT_HOME="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"

if [ ! -f "${AGENT_CONFIG:-$AGENT_HOME/config.sh}" ]; then
  echo "agent harness: config file not found: ${AGENT_CONFIG:-$AGENT_HOME/config.sh}" >&2
  return 1
fi
# shellcheck disable=SC1090
. "${AGENT_CONFIG:-$AGENT_HOME/config.sh}"

agent_root() {
  local top
  top="$(git -C "$AGENT_HOME" rev-parse --show-toplevel 2>/dev/null)" || return 1
  [ -n "$top" ] || return 1
  (cd "$top" && pwd -P)
}

# work_root <path>: the work tree that holds <path>. A file in another work tree of this repository
# (git worktree) is judged there, by that work tree's HEAD, also when this checkout's hook runs.
work_root() {
  local p="$1" root dir top mine theirs
  root="$(agent_root)" || return 0
  case "$p" in /*) ;; *) p="$PWD/$p" ;; esac
  dir="$p"
  while [ ! -d "$dir" ]; do dir="$(dirname "$dir")"; done
  top="$(git -C "$dir" rev-parse --show-toplevel 2>/dev/null)" || top=""
  if [ -n "$top" ]; then top="$(cd "$top" && pwd -P)" || top=""; fi
  if [ -n "$top" ] && [ "$top" != "$root" ]; then
    mine="$(cd "$root" && cd "$(git rev-parse --git-common-dir 2>/dev/null)" 2>/dev/null && pwd -P)" || mine=""
    theirs="$(cd "$top" && cd "$(git rev-parse --git-common-dir 2>/dev/null)" 2>/dev/null && pwd -P)" || theirs=""
    if [ -n "$mine" ] && [ "$mine" = "$theirs" ]; then
      printf '%s\n' "$top"
      return 0
    fi
  fi
  printf '%s\n' "$root"
}

state_dir() {
  local root d
  root="$(agent_root)" || return 1
  d="$(git -C "$root" rev-parse --git-path agent)" || return 1
  case "$d" in /*) ;; *) d="$root/$d" ;; esac
  mkdir -p "$d"
  printf '%s\n' "$d"
}

tree_hash() {
  local root sd idx real out
  root="$(agent_root)" || return 1
  sd="$(state_dir)" || return 1
  idx="$sd/index.$$"
  real="$(git -C "$root" rev-parse --git-path index)"
  case "$real" in /*) ;; *) real="$root/$real" ;; esac
  rm -f "$idx" "$idx.lock"
  if [ -f "$real" ]; then cp "$real" "$idx"; fi
  out="$(cd "$root" && GIT_INDEX_FILE="$idx" git add -A >/dev/null 2>&1 && GIT_INDEX_FILE="$idx" git write-tree)" || {
    rm -f "$idx" "$idx.lock"
    return 1
  }
  rm -f "$idx" "$idx.lock"
  printf '%s\n' "$out"
}

rel_path() { # rel_path <path> [work tree]: the path inside the work tree, nothing when it is outside
  local p="$1" root="${2:-}" dir base phys
  if [ -z "$root" ]; then root="$(agent_root)" || return 0; fi
  case "$p" in /*) ;; *) p="$PWD/$p" ;; esac
  # find the deepest existing folder, resolve it, append the rest
  dir="$p"
  base=""
  while [ ! -d "$dir" ]; do
    base="/$(basename "$dir")$base"
    dir="$(dirname "$dir")"
  done
  phys="$(cd "$dir" && pwd -P)$base"
  case "$phys" in
    "$root"/*) printf '%s\n' "${phys#"$root"/}" ;;
  esac
  return 0
}

in_commit() { # in_commit <commit> <path> [work tree]
  local root="${3:-}"
  if [ -z "$root" ]; then root="$(agent_root)" || return 1; fi
  git -C "$root" cat-file -e "$1:$2" 2>/dev/null
}

mark_baseline() {
  (
    set +e
    sd="$(state_dir)" || exit 0
    f="$sd/baseline"
    [ -e "$f" ] && exit 0
    th="$(tree_hash)" || exit 0
    head="$(git -C "$(agent_root)" rev-parse -q --verify HEAD 2>/dev/null)"
    printf '%s\n%s\n' "$th" "$head" > "$f"
  ) 2>/dev/null
  return 0
}

log_gate() {
  (
    set +e
    sd="$(state_dir)" || exit 0
    f="$sd/gate.log"
    printf '%s %s\n' "$(date +%Y-%m-%dT%H:%M:%S)" "$*" >> "$f"
    tail -n 200 "$f" > "$f.tmp.$$" && mv "$f.tmp.$$" "$f"
  ) 2>/dev/null
  return 0
}
