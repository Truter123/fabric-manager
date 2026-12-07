#!/usr/bin/env bash
# Agent harness: quiet build with the real exit code.
#   verify.sh                  quick check of uncommitted work
#   verify.sh <filter>         exactly this test class or method, e.g. CalcTest or 'CalcTest#addsNumbers'
#   verify.sh --full           the whole build
#   verify.sh --gate <tree>    quick check for the files changed since <tree> (called by gate.sh)

MODE=quick
FILTER=""
FROM_TREE=""
while [ $# -gt 0 ]; do
  case "$1" in
    --full) MODE=full ;;
    --gate) MODE=gate; shift; FROM_TREE="${1:-}" ;;
    *) MODE=filter; FILTER="$1" ;;
  esac
  shift
done

SELF="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
# shellcheck disable=SC1091
. "$SELF/lib.sh" || exit 1

root="$(agent_root)" || { echo "verify: not inside a git repository" >&2; exit 1; }
cd "$root" || exit 1
state="$(tree_hash)" || { echo "verify: cannot read the working tree" >&2; exit 1; }
sd="$(state_dir)" || exit 1

if [ "$MODE" = gate ] && [ -z "$FROM_TREE" ]; then
  echo "verify: --gate needs a tree id" >&2
  exit 64
fi

# The build runs in BUILD_DIR (monorepo: the backend folder). Git and the log stay at the repo root.
bd="${BUILD_DIR:-.}"
case "$bd" in
  /*|..|../*|*/..|*/../*) bd_bad=1 ;;
  *) bd_bad=0 ;;
esac
bd="${bd#./}"
bd="${bd%/}"
[ -n "$bd" ] || bd=.
if [ "$bd_bad" = 1 ] || [ ! -d "$root/$bd" ]; then
  echo "verify: BUILD_DIR '${BUILD_DIR:-.}' is not a folder inside this repo" >&2
  exit 64
fi
bdir="$root/$bd"
case "$LOG" in
  /*) logfile="$LOG" ;;
  *) logfile="$root/$LOG" ;;
esac

# in_build <path>: is this repo-relative path inside the build folder?
in_build() {
  [ "$bd" = . ] && return 0
  case "$1" in
    "$bd"/*) return 0 ;;
  esac
  return 1
}

case "$BUILD" in
  maven)
    tool="${AGENT_MVN:-}"
    if [ -z "$tool" ]; then
      if [ -f "$bdir/mvnw" ] && [ -x "$bdir/mvnw" ]; then tool=./mvnw; else tool=mvn; fi
    fi
    ;;
  gradle)
    tool="${AGENT_GRADLE:-}"
    if [ -z "$tool" ]; then
      if [ -f "$bdir/gradlew" ] && [ -x "$bdir/gradlew" ]; then tool=./gradlew; else tool=gradle; fi
    fi
    ;;
  *)
    echo "verify: unknown BUILD '$BUILD' (use maven or gradle)" >&2
    exit 64
    ;;
esac

# --- related tests (quick and gate)
CANDS=""
NCANDS=0
if [ "$MODE" = quick ] || [ "$MODE" = gate ]; then
  TESTNAMES=""
  while IFS= read -r -d '' p; do
    in_build "$p" || continue
    case "$p" in
      *.java|*.groovy|*.kt)
        if [[ $p =~ $TEST_RE ]]; then
          b="${p##*/}"
          TESTNAMES="${TESTNAMES}${b%.*}
"
        fi
        ;;
    esac
  done < <(git ls-tree -r --name-only -z "$state")

  if [ "$MODE" = gate ]; then
    from="$FROM_TREE"
  else
    from="$(git rev-parse -q --verify HEAD 2>/dev/null)"
  fi
  if [ -n "$from" ]; then
    list_cmd=(git diff --name-only --no-renames -z "$from" "$state")
  else
    list_cmd=(git ls-tree -r --name-only -z "$state")
  fi

  while IFS= read -r -d '' p; do
    in_build "$p" || continue
    case "$p" in
      *.java|*.groovy|*.kt) ;;
      *) continue ;;
    esac
    b="${p##*/}"
    name="${b%.*}"
    cl=""
    if [[ $p =~ $TEST_RE ]]; then
      for s in ${TEST_SUFFIXES:-Test Tests Spec}; do
        case "$name" in
          *"$s") cl="$name" ;;
        esac
      done
    else
      for s in ${TEST_SUFFIXES:-Test Tests Spec}; do
        cl="${cl}${cl:+ }${name}${s}"
      done
    fi
    for c in $cl; do
      printf '%s' "$TESTNAMES" | grep -Fxq -- "$c" || continue
      printf '%s\n' "$CANDS" | grep -Fxq -- "$c" && continue
      [ "$NCANDS" -ge 30 ] && continue
      CANDS="${CANDS}${c}
"
      NCANDS=$((NCANDS + 1))
    done
  done < <("${list_cmd[@]}" 2>/dev/null)
fi

# --- build command
TESTS_LABEL=all
CMD=("$tool")
if [ "$MODE" = full ]; then
  if [ "$BUILD" = maven ]; then CMD=("$tool" -q -B verify); else CMD=("$tool" -q build); fi
elif [ "$MODE" = filter ]; then
  TESTS_LABEL="$FILTER"
  if [ "$BUILD" = maven ]; then
    CMD=("$tool" -q -B test "-Dtest=$FILTER" -Dsurefire.failIfNoSpecifiedTests=false)
  else
    # Gradle writes a test method as Class.method; accept Class#method here too.
    CMD=("$tool" -q test --tests "${FILTER/\#/.}")
  fi
else
  if [ "$NCANDS" -eq 0 ]; then
    TESTS_LABEL=compile-only
    if [ "$BUILD" = maven ]; then CMD=("$tool" -q -B test-compile); else CMD=("$tool" -q testClasses); fi
  else
    TESTS_LABEL="$(printf '%s' "$CANDS" | paste -sd, -)"
    if [ "$BUILD" = maven ]; then
      CMD=("$tool" -q -B test "-Dtest=$TESTS_LABEL" -Dsurefire.failIfNoSpecifiedTests=false)
    else
      CMD=("$tool" -q test)
      while IFS= read -r c; do
        [ -n "$c" ] && CMD=("${CMD[@]}" --tests "$c")
      done <<EOF
$CANDS
EOF
    fi
  fi
fi

mkdir -p "$(dirname "$logfile")"

# A time mark that is strictly older than every report this build writes.
: > "$sd/start"
while :; do
  : > "$sd/tick"
  [ "$sd/tick" -nt "$sd/start" ] && break
  sleep 0.02 2>/dev/null || sleep 1
done

start="$(date +%s)"
( cd "$bdir" && "${CMD[@]}" ) > "$logfile" 2>&1
rc=$?
elapsed=$(( $(date +%s) - start ))

# How many tests really ran: the sum of tests="N" in the test reports written by this build.
ran=0
REPORTS=()
while IFS= read -r -d '' f; do
  # bash compares the times itself: "find -newer" counts whole seconds on some systems (busybox)
  [ "$f" -nt "$sd/start" ] || continue
  REPORTS=("${REPORTS[@]}" "$f")
  n="$(grep -m1 -o 'tests="[0-9]*"' "$f" 2>/dev/null | tr -dc '0-9')"
  ran=$((ran + ${n:-0}))
done < <(find "$bd" -name .git -prune -o -type f -name 'TEST-*.xml' \
  \( -path '*/surefire-reports/*' -o -path '*/failsafe-reports/*' -o -path '*/test-results/*' \) -print0 2>/dev/null)
rm -f "$sd/start" "$sd/tick"
ran_label="$ran"
if [ "$BUILD" = gradle ] && [ "$ran" -eq 0 ] && [ "$TESTS_LABEL" != compile-only ]; then
  ran_label=up-to-date   # Gradle does not run tests again when nothing changed
fi

# Maven with a test name that matches nothing ends green with zero tests. A typo must not look like a pass.
if [ "$rc" -eq 0 ] && [ "$BUILD" = maven ] && [ "$MODE" = filter ] && [ "$ran" -eq 0 ]; then
  echo "verify: no test ran for '$FILTER'. Check the name." >> "$logfile"
  rc=3
fi

if [ "$rc" -eq 0 ]; then
  if [ "$MODE" != filter ]; then
    case "$MODE" in
      gate) covered="$FROM_TREE" ;;
      full) covered=full ;;
      *)
        covered="$(git rev-parse -q --verify 'HEAD^{tree}' 2>/dev/null)"
        [ -n "$covered" ] || covered=4b825dc642cb6eb9a060e54bf8d69288fbee4904
        ;;
    esac
    printf '%s\n%s\n' "$state" "$covered" > "$sd/green"
  fi
  echo "VERIFY ok mode=$MODE tests=$TESTS_LABEL ran=$ran_label time=${elapsed}s"
  exit 0
fi

# 1. The failing tests by name, read from the reports (Gradle with -q does not print them).
if [ "${#REPORTS[@]}" -gt 0 ]; then
  awk '
    function dec(s) {   # XML entities back to plain text, line breaks to spaces
      gsub(/&#1[03];|&#9;/, " ", s); gsub(/&lt;/, "<", s); gsub(/&gt;/, ">", s)
      gsub(/&quot;/, "\"", s); gsub(/&apos;/, "\047", s); gsub(/&amp;/, "\\&", s); gsub(/  +/, " ", s)
      return s
    }
    /<testcase / { tc = $0 }
    /<(failure|error)[ >]/ {
      name = tc; cls = tc; msg = ""
      sub(/.* name="/, "", name); sub(/".*/, "", name)
      sub(/.* classname="/, "", cls); sub(/".*/, "", cls)
      if ($0 ~ /message="/) { msg = $0; sub(/.*message="/, "", msg); sub(/".*/, "", msg) }
      print "FAILED " dec(cls) "." dec(name) ": " substr(dec(msg), 1, 200)
    }' "${REPORTS[@]}" 2>/dev/null | head -n 20
fi
# 2. The end of the log without the build tool's fixed footer. The full log stays on disk.
grep -Ev '^\[ERROR\] *$|Re-run Maven using|To see the full stack trace|For more information about the errors|\[Help [0-9]+\]|See dump files|^\* Try:$|^> Run with --|^> Get more help at' "$logfile" \
  | awk 'NF || blank == 0 { print } { blank = (NF == 0) }' | tail -n 30
echo "VERIFY FAILED exit=$rc mode=$MODE log=$LOG"
exit "$rc"
