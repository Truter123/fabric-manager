#!/usr/bin/env bash
# Self-test of the agent harness. No network, no build tool. Run: bash scripts/agent/selftest.sh
# Runs a COPY of this folder inside a throw-away git repo.
set -u

KIT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"

export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null
export GIT_AUTHOR_NAME=selftest GIT_AUTHOR_EMAIL=selftest@example.com
export GIT_COMMITTER_NAME=selftest GIT_COMMITTER_EMAIL=selftest@example.com

SANDBOX="$(mktemp -d)" || { echo "cannot create a temp folder" >&2; exit 1; }
SANDBOX="$(cd "$SANDBOX" && pwd -P)"
trap 'rm -rf "$SANDBOX"' EXIT

PASS=0
FAIL=0

check() { # check <name> <expected> <actual>
  if [ "$2" = "$3" ]; then
    PASS=$((PASS + 1))
  else
    FAIL=$((FAIL + 1))
    echo "FAIL $1: expected [$2] got [$3]"
  fi
}

# --- sandbox: a repo with fixtures and a copy of the kit
R="$SANDBOX/repo"
mkdir -p "$R"
(
  cd "$R" || exit 1
  git init -q . || exit 1
  mkdir -p src/main/java/app src/test/java/app src/test/groovy/app \
    src/main/resources/db/migration src/main/resources/db/changelog .claude scripts
  echo 'class Calc {}' > src/main/java/app/Calc.java
  echo 'class CalcTest {}' > src/test/java/app/CalcTest.java
  echo 'class MyTest {}' > "src/test/java/app/My Test.java"
  echo 'class CalcSpec {}' > src/test/groovy/app/CalcSpec.groovy
  echo 'create table t(id int);' > src/main/resources/db/migration/V1__init.sql
  echo '<databaseChangeLog/>' > src/main/resources/db/changelog/001.xml
  echo '{}' > .claude/settings.json
  echo 'target/' > .gitignore
  cp -R "$KIT" scripts/agent
  rm -f scripts/agent/index.*
  # The patterns under test are this project's own. The build settings are fixed for the cases below.
  printf '%s\n' '' 'BUILD=maven' 'LOG=target/agent-verify.log' 'MAX_RED=3' 'QUICK_TIMEOUT=240' \
    "TEST_SUFFIXES='Test Tests Spec'" >> scripts/agent/config.sh
  git add -A && git commit -q -m fixtures
) || { echo "sandbox setup failed" >&2; exit 1; }

GUARD="$R/scripts/agent/guard.sh"
OUT=""
ERR=""
RC=0

# run_guard <json>: sets RC, OUT, ERR. Extra env can be given by the caller as a prefix via `env`.
run_guard() {
  local o="$SANDBOX/out" e="$SANDBOX/err"
  printf '%s' "$1" | bash "$GUARD" ${GUARD_ARGS:-} >"$o" 2>"$e"
  RC=$?
  OUT="$(cat "$o")"
  ERR="$(cat "$e")"
}

claude_json() { # claude_json <tool> <field> <path>
  jq -nc --arg t "$1" --arg f "$2" --arg p "$3" '{session_id:"s",cwd:"/",tool_name:$t,tool_input:{($f):$p}}'
}

agy_json() { # agy_json <tool> <path> [arg name]: the shape agy 1.5.25 sends (edit_file with Path)
  jq -nc --arg t "$1" --arg p "$2" --arg k "${3:-Path}" '{hookEventName:"PreToolUse",toolCall:{name:$t,args:{($k):$p}},cwd:"/"}'
}

# guard_case <name> <expected rc> <path> [tool] [field]
guard_case() {
  run_guard "$(claude_json "${4:-Edit}" "${5:-file_path}" "$3")"
  check "$1" "$2" "$RC"
}

# --- guard
guard_case "1 committed java test" 2 "$R/src/test/java/app/CalcTest.java"
check "1 stderr starts with BLOCKED:" "BLOCKED:" "${ERR%% *}"
guard_case "2 committed groovy spec" 2 "$R/src/test/groovy/app/CalcSpec.groovy"
guard_case "3 new test file" 0 "$R/src/test/java/app/NewTest.java"
check "3 empty stdout" "" "$OUT"
guard_case "4 new test in new folder" 0 "$R/src/test/java/app/sub/DeepTest.java"
ALLOW_TEST_EDITS=1 run_guard "$(claude_json Edit file_path "$R/src/test/java/app/CalcTest.java")"
check "5 ALLOW_TEST_EDITS opens committed test" 0 "$RC"
guard_case "6 committed flyway file" 2 "$R/src/main/resources/db/migration/V1__init.sql"
guard_case "7 committed liquibase file" 2 "$R/src/main/resources/db/changelog/001.xml"
guard_case "8 new migration" 0 "$R/src/main/resources/db/migration/V2__add.sql"
guard_case "9a .env" 2 "$R/.env"
guard_case "9b .env.local" 2 "$R/.env.local"
guard_case "9c pem" 2 "$R/config/app.pem"
guard_case "9d application-local.yml" 2 "$R/src/main/resources/application-local.yml"
guard_case "10 production file" 0 "$R/src/main/java/app/Calc.java"
guard_case "11a committed harness file" 2 "$R/scripts/agent/config.sh"
guard_case "11b committed .claude/settings.json" 2 "$R/.claude/settings.json"
ALLOW_TEST_EDITS=1 run_guard "$(claude_json Edit file_path "$R/src/main/resources/db/migration/V1__init.sql")"
check "12 ALLOW_TEST_EDITS does not open migrations" 2 "$RC"
guard_case "13 NotebookEdit shape" 2 "$R/src/test/java/app/CalcTest.java" NotebookEdit notebook_path
run_guard '{"tool_name":"Bash","tool_input":{"command":"ls"}}'
check "14 Bash tool call" 0 "$RC"
mkdir -p "$SANDBOX/outside"
guard_case "15a file outside the repo" 0 "$SANDBOX/outside/notes.txt"
guard_case "15b .env outside the repo" 2 "$SANDBOX/outside/.env"
guard_case "16 committed path with a space" 2 "$R/src/test/java/app/My Test.java"
ln -s repo "$SANDBOX/link"
guard_case "17 repo reached through a symlink" 2 "$SANDBOX/link/src/test/java/app/CalcTest.java"
run_guard 'not json'
check "18 bad JSON fails closed" 2 "$RC"

# 19: jq not on PATH
NOJQ="$SANDBOX/nojq-bin"
mkdir -p "$NOJQ"
for t in bash git cat dirname basename grep mkdir cp rm tail mv date env sed head; do
  p="$(command -v "$t" 2>/dev/null || true)"
  case "$p" in /*) ln -s "$p" "$NOJQ/$t" ;; esac
done
printf '%s' "$(claude_json Edit file_path "$R/src/main/java/app/Calc.java")" | PATH="$NOJQ" bash "$GUARD" >/dev/null 2>&1
check "19 jq missing fails closed" 2 "$?"

printf '%s' "$(claude_json Edit file_path "$R/src/main/java/app/Calc.java")" | AGENT_CONFIG=/nonexistent bash "$GUARD" >/dev/null 2>&1
check "20 missing config fails closed" 2 "$?"

# 21: repo with no commit
R2="$SANDBOX/repo2"
mkdir -p "$R2"
(cd "$R2" && git init -q . && mkdir -p src/test scripts && cp -R "$KIT" scripts/agent && rm -f scripts/agent/index.*)
G2="$R2/scripts/agent/guard.sh"
printf '%s' "$(claude_json Edit file_path "$R2/src/test/FooTest.java")" | bash "$G2" >/dev/null 2>&1
check "21a no commit: test path" 0 "$?"
printf '%s' "$(claude_json Edit file_path "$R2/.env")" | bash "$G2" >/dev/null 2>&1
check "21b no commit: .env" 2 "$?"

# 22: baseline
GD="$(git -C "$R" rev-parse --absolute-git-dir)"
BL="$GD/agent/baseline"
test -f "$BL" && n="$(wc -l < "$BL" | tr -d ' ')" || n=missing
check "22a baseline has 2 lines" 2 "$n"
b1="$(cat "$BL")"
guard_case "22 second call" 0 "$R/src/main/java/app/Calc.java"
check "22b baseline unchanged" "$b1" "$(cat "$BL")"

# 23-25: agy protocol
GUARD_ARGS=--agy run_guard "$(agy_json edit_file "$R/src/test/java/app/CalcTest.java")"
check "23a agy block exit" 0 "$RC"
check "23b agy block decision" deny "$(printf '%s' "$OUT" | jq -r '.decision')"
check "23c agy block reason" 1 "$(printf '%s' "$OUT" | jq -r 'if (.reason // "") | startswith("BLOCKED:") then 1 else 0 end')"
GUARD_ARGS=--agy run_guard "$(agy_json edit_file "$R/src/main/java/app/Calc.java")"
check "24a agy allow exit" 0 "$RC"
check "24b agy allow stdout" '{"decision":"allow"}' "$OUT"
GUARD_ARGS=--agy run_guard "$(agy_json edit_file "$R/src/main/resources/db/migration/V1__init.sql")"
check "25a agy block migration" deny "$(printf '%s' "$OUT" | jq -r '.decision')"
run_guard "$(agy_json write_to_file "$R/src/test/java/app/CalcTest.java" TargetFile)"
check "25b agy shape without the flag, other arg name" deny "$(printf '%s' "$OUT" | jq -r '.decision')"
GUARD_ARGS=--agy run_guard "$(agy_json read_file "$R/src/test/java/app/My Test.java")"
check "25c agy reason is valid JSON for a path with a space" deny "$(printf '%s' "$OUT" | jq -r '.decision')"
printf '%s' "$(agy_json edit_file "$R/src/main/java/app/Calc.java")" | PATH="$NOJQ" bash "$GUARD" --agy > "$SANDBOX/out" 2>/dev/null
check "25d agy: jq missing fails closed, exit" 0 "$?"
check "25d agy: jq missing fails closed, decision" deny "$(jq -r '.decision' "$SANDBOX/out")"
printf '%s' "$(agy_json edit_file "$R/src/main/java/app/Calc.java")" | AGENT_CONFIG=/nonexistent bash "$GUARD" --agy > "$SANDBOX/out" 2>/dev/null
check "25e agy: missing config fails closed" deny "$(jq -r '.decision' "$SANDBOX/out")"

# --- lib
LIBRUN() { (cd "$R" && bash -c '. "$1"; shift; "$@"' _ "$R/scripts/agent/lib.sh" "$@"); }

h1="$(LIBRUN tree_hash)"
h2="$(LIBRUN tree_hash)"
check "26a tree_hash stable" "$h1" "$h2"
st1="$(git -C "$R" status --porcelain)"
ls1="$(git -C "$R" ls-files -s)"
echo 'class Calc { int x; }' > "$R/src/main/java/app/Calc.java"
h3="$(LIBRUN tree_hash)"
check "26b tree_hash changes on edit" 1 "$([ "$h3" != "$h2" ] && echo 1 || echo 0)"
echo 'class Calc {}' > "$R/src/main/java/app/Calc.java"
echo x > "$R/src/main/java/app/New.java"
h4="$(LIBRUN tree_hash)"
check "26c tree_hash changes on new file" 1 "$([ "$h4" != "$h2" ] && echo 1 || echo 0)"
rm -f "$R/src/main/java/app/New.java"
mkdir -p "$R/target"
echo x > "$R/target/out.class"
h5="$(LIBRUN tree_hash)"
check "26d tree_hash ignores target/" "$h2" "$h5"
rm -rf "$R/target"
check "26e status unchanged" "$st1" "$(git -C "$R" status --porcelain)"
check "26f index unchanged" "$ls1" "$(git -C "$R" ls-files -s)"

# 27: linked worktree
W="$SANDBOX/wt"
git -C "$R" worktree add -q "$W" -b wt-branch >/dev/null 2>&1
wsd="$(cd "$W" && bash -c '. scripts/agent/lib.sh; state_dir')"
wgd="$(git -C "$W" rev-parse --absolute-git-dir)"
check "27a worktree state_dir in its git dir" "$wgd/agent" "$wsd"
printf '%s' "$(claude_json Edit file_path "$W/src/test/java/app/CalcTest.java")" | bash "$W/scripts/agent/guard.sh" >/dev/null 2>&1
check "27b worktree guard blocks committed test" 2 "$?"

# The guard of one checkout judges a file in another work tree of the same repository there (27c-27m).
guard_case "27c other worktree: committed test" 2 "$W/src/test/java/app/CalcTest.java"
check "27c the message names the path inside that worktree" "BLOCKED: src/test/java/app/CalcTest.java" "$(printf '%s' "$ERR" | cut -d' ' -f1-2)"
guard_case "27d other worktree: committed harness file" 2 "$W/scripts/agent/guard.sh"
guard_case "27e other worktree: committed migration" 2 "$W/src/main/resources/db/migration/V1__init.sql"
guard_case "27f other worktree: new test file" 0 "$W/src/test/java/app/FreshTest.java"
guard_case "27g other worktree: production file" 0 "$W/src/main/java/app/Calc.java"
echo 'class BranchTest {}' > "$W/src/test/java/app/BranchTest.java"
git -C "$W" add -A >/dev/null 2>&1 && git -C "$W" commit -q -m "a test on the worktree branch only" >/dev/null 2>&1
guard_case "27h other worktree: a test committed only on its branch" 2 "$W/src/test/java/app/BranchTest.java"
guard_case "27i this checkout has no such test" 0 "$R/src/test/java/app/BranchTest.java"
printf '%s' "$(claude_json Edit file_path "$R/src/test/java/app/CalcTest.java")" | bash "$W/scripts/agent/guard.sh" >/dev/null 2>&1
check "27j the worktree's guard blocks a committed test of the main checkout" 2 "$?"
NW="$R/.claude/worktrees/nested"
git -C "$R" worktree add -q "$NW" -b nested-branch >/dev/null 2>&1
guard_case "27k worktree inside the checkout: committed test" 2 "$NW/src/test/java/app/CalcTest.java"
rm -rf "$R/.claude/worktrees"
git -C "$R" worktree prune >/dev/null 2>&1
check "27k status unchanged after the nested worktree" "$st1" "$(git -C "$R" status --porcelain)"
OTHER="$SANDBOX/other-repo"
mkdir -p "$OTHER/src/test"
(cd "$OTHER" && git init -q . && echo x > src/test/OtherTest.java && git add -A && git commit -q -m other) >/dev/null 2>&1
guard_case "27l a committed test of another repository is not judged here" 0 "$OTHER/src/test/OtherTest.java"
guard_case "27m a secret in another repository" 2 "$OTHER/.env"

# --- gate
GATE="$R/scripts/agent/gate.sh"
VER="$R/scripts/agent/verify.sh"
SD="$GD/agent"
STUBS="$SANDBOX/stubs"
mkdir -p "$STUBS"
printf '#!/bin/sh\nd="$(dirname "$0")"\necho x >> "$d/count"\necho "$@" >> "$d/argl"\nexit "$(cat "$d/rc")"\n' > "$STUBS/verify-stub.sh"
printf '#!/bin/sh\nexec sleep 3\n' > "$STUBS/sleep-stub.sh"
# The build stub records its arguments and, like a real build, writes a test report (mtests = how many tests "ran").
printf '%s\n' '#!/bin/sh' 'd="$(dirname "$0")"' 'echo "$@" > "$d/args"' 'pwd > "$d/pwd"' \
  'echo "${JAVA_HOME:-}" > "$d/jhome"' 'echo NOISE' \
  '[ -f "$d/mout" ] && cat "$d/mout"' \
  'if [ -f "$d/mxml" ]; then' \
  '  mkdir -p target/surefire-reports && cp "$d/mxml" target/surefire-reports/TEST-stub.xml' \
  'elif [ -f "$d/mtests" ]; then' \
  '  mkdir -p target/surefire-reports' \
  '  printf "<testsuite name=\"stub\" tests=\"%s\">\n" "$(cat "$d/mtests")" > target/surefire-reports/TEST-stub.xml' \
  'fi' \
  'exit "$(cat "$d/mrc")"' > "$STUBS/build-stub.sh"
chmod +x "$STUBS"/*.sh
FIRST="$(git -C "$R" rev-parse HEAD)"
MAINB="$(git -C "$R" symbolic-ref --short HEAD)"

reset_case() {
  git -C "$R" checkout -q -f "$MAINB" >/dev/null 2>&1
  git -C "$R" reset -q --hard "$FIRST"
  git -C "$R" clean -qfd
  git -C "$R" branch -q -D feat >/dev/null 2>&1
  local f
  for f in "$SD"/*; do
    case "$f" in */gate.log) ;; *) rm -f "$f" ;; esac
  done
  : > "$STUBS/count"
  : > "$STUBS/argl"
  echo 0 > "$STUBS/rc"
  echo 0 > "$STUBS/mrc"
  echo 2 > "$STUBS/mtests"
  rm -f "$STUBS/args" "$STUBS/mout" "$STUBS/mxml" "$STUBS/pwd" "$STUBS/wrap" "$STUBS/jhome"
}

contains() { case "$2" in *"$1"*) echo 1 ;; *) echo 0 ;; esac; }
calls() { wc -l < "$STUBS/count" | tr -d ' '; }
set_rc() { echo "$1" > "$STUBS/rc"; }
cur_tree() { LIBRUN tree_hash; }
present() { [ -e "$1" ] && echo present || echo gone; }
edit_calc() { echo "class Calc { int v$1; }" > "$R/src/main/java/app/Calc.java"; }
jqo() { printf '%s' "$OUT" | jq -r "$1" 2>/dev/null; }
mark() { bash "$GATE" --mark >/dev/null 2>&1; }

# run_gate <stdin> <args...>: sets RC, OUT, ERR
run_gate() {
  local in="$1" o="$SANDBOX/out" e="$SANDBOX/err"
  shift
  printf '%s' "$in" | AGENT_VERIFY="${STUB_VERIFY:-$STUBS/verify-stub.sh}" bash "$GATE" "$@" >"$o" 2>"$e"
  RC=$?
  OUT="$(cat "$o")"
  ERR="$(cat "$e")"
}
INACT='{"stop_hook_active":false}'
ACT='{"stop_hook_active":true}'

# G1
reset_case
run_gate "$INACT" --stop
check "G1 no baseline: exit" 0 "$RC"
check "G1 no baseline: stdout" "" "$OUT"
check "G1 no baseline: stub not called" 0 "$(calls)"

# G2
reset_case
o="$(bash "$GATE" --mark)"
check "G2 mark prints nothing" "" "$o"
check "G2 baseline has 2 lines" 2 "$(wc -l < "$SD/baseline" | tr -d ' ')"
b1="$(cat "$SD/baseline")"
edit_calc 1
bash "$GATE" --mark
check "G2 second mark leaves baseline" "$b1" "$(cat "$SD/baseline")"

# G3
reset_case
mark
run_gate "$INACT" --stop
check "G3 no change: exit" 0 "$RC"
check "G3 no change: stdout" "" "$OUT"
check "G3 no change: stub not called" 0 "$(calls)"
check "G3 baseline removed" gone "$(present "$SD/baseline")"

# G4 and G5
reset_case
mark
pre="$(cur_tree)"
edit_calc 1
run_gate "$INACT" --stop
check "G4 green: exit" 0 "$RC"
check "G4 stub called once" 1 "$(calls)"
check "G4 green is current tree" "$(cur_tree)" "$(sed -n 1p "$SD/green")"
check "G4 baseline removed" gone "$(present "$SD/baseline")"
printf '%s\n%s\n' "$pre" "$(git -C "$R" rev-parse HEAD)" > "$SD/baseline"
run_gate "$INACT" --stop
check "G5 memo: exit" 0 "$RC"
check "G5 memo: stub not called again" 1 "$(calls)"
check "G5 memo: logged" 1 "$(contains green-cached "$(cat "$SD/gate.log")")"

# G6, G7, G8
reset_case
mark
edit_calc 1
set_rc 1
run_gate "$INACT" --stop
check "G6 red: exit" 2 "$RC"
check "G6 stderr has GATE:" 1 "$(contains 'GATE:' "$ERR")"
check "G6 stderr has verify failed" 1 "$(contains 'verify failed' "$ERR")"
check "G6 reported is current tree" "$(cur_tree)" "$(cat "$SD/reported")"
check "G6 red_count" 1 "$(cat "$SD/red_count")"
check "G6 baseline kept" present "$(present "$SD/baseline")"
run_gate "$ACT" --stop
check "G7 give up: exit" 0 "$RC"
check "G7 same tree: no second build" 1 "$(calls)"
check "G7 systemMessage has GATE:" 1 "$(contains 'GATE:' "$(jqo .systemMessage)")"
check "G7 systemMessage keeps the verdict" 1 "$(contains 'verify failed' "$(jqo .systemMessage)")"
check "G7 red is current tree" "$(cur_tree)" "$(sed -n 1p "$SD/red")"
check "G7 baseline removed" gone "$(present "$SD/baseline")"
n="$(calls)"
mark
run_gate "$INACT" --stop
check "G8 still red: exit" 0 "$RC"
check "G8 still red: message" 1 "$(contains 'still red' "$(jqo .systemMessage)")"
check "G8 stub not called again" "$n" "$(calls)"

# G9
reset_case
mark
set_rc 1
edit_calc 1
run_gate "$INACT" --stop
check "G9 v1" 2 "$RC"
edit_calc 2
run_gate "$ACT" --stop
check "G9 v2" 2 "$RC"
edit_calc 3
run_gate "$ACT" --stop
check "G9 v3" 2 "$RC"
edit_calc 4
run_gate "$ACT" --stop
check "G9 v4 gave up: exit" 0 "$RC"
check "G9 v4 gave up: message" 1 "$(contains 'GATE:' "$(jqo .systemMessage)")"

# G10
reset_case
mark
edit_calc 1
set_rc 1
run_gate "$INACT" --stop
check "G10 first stop blocks" 2 "$RC"
set_rc 0
edit_calc 2
run_gate "$ACT" --stop
check "G10 fixed: exit" 0 "$RC"
check "G10 fixed: stdout" "" "$OUT"
check "G10 green is current tree" "$(cur_tree)" "$(sed -n 1p "$SD/green")"
check "G10 no red" gone "$(present "$SD/red")"
check "G10 no reported" gone "$(present "$SD/reported")"

# G11
T="src/test/java/app/CalcTest.java"
reset_case
mark
echo 'class CalcTest { int x; }' > "$R/$T"
run_gate "$INACT" --stop
check "G11 frozen test: exit" 2 "$RC"
check "G11 message" 1 "$(contains 'frozen test changed' "$ERR")"
check "G11 path" 1 "$(contains "$T" "$ERR")"
check "G11 stub not called" 0 "$(calls)"

# G12
reset_case
mark
echo 'class CalcTest { int x; }' > "$R/$T"
ALLOW_TEST_EDITS=1 run_gate "$INACT" --stop
check "G12 ALLOW_TEST_EDITS: exit" 0 "$RC"
check "G12 stub not called" 0 "$(calls)"

# G13
reset_case
mark
rm -f "$R/$T"
run_gate "$INACT" --stop
check "G13 deleted test: exit" 2 "$RC"
check "G13 message" 1 "$(contains 'frozen test changed' "$ERR")"

# G14
reset_case
mark
echo 'class NewTest {}' > "$R/src/test/java/app/NewTest.java"
run_gate "$INACT" --stop
check "G14 new test: exit" 0 "$RC"
check "G14 stub not called" 0 "$(calls)"

# G15
reset_case
mark
printf '@Ignore\nclass NewTest {}\n' > "$R/src/test/java/app/NewTest.java"
run_gate "$INACT" --stop
check "G15 skip marker: exit" 2 "$RC"
check "G15 message" 1 "$(contains 'new skip marker' "$ERR")"

# G16
reset_case
mark
echo '@PendingFeature' >> "$R/src/test/groovy/app/CalcSpec.groovy"
ALLOW_TEST_EDITS=1 run_gate "$INACT" --stop
check "G16 marker with ALLOW_TEST_EDITS: exit" 2 "$RC"
check "G16 message" 1 "$(contains 'new skip marker' "$ERR")"

# G17
reset_case
mark
echo 'alter table t add c int;' >> "$R/src/main/resources/db/migration/V1__init.sql"
run_gate "$INACT" --stop
check "G17 frozen migration: exit" 2 "$RC"
check "G17 message" 1 "$(contains 'frozen file changed' "$ERR")"
reset_case
mark
echo 'create table u(id int);' > "$R/src/main/resources/db/migration/V2__add.sql"
run_gate "$INACT" --stop
check "G17 new migration: exit" 0 "$RC"
check "G17 new migration: stub called" 1 "$(calls)"

# G18
reset_case
mark
echo 'notes' >> "$R/README.md"
run_gate "$INACT" --stop
check "G18 README: exit" 0 "$RC"
check "G18 stub not called" 0 "$(calls)"

# G19
reset_case
mark
echo 'class CalcTest { int x; }' > "$R/$T"
git -C "$R" commit -qam x
run_gate "$INACT" --stop
check "G19 committed change: exit" 2 "$RC"
check "G19 message" 1 "$(contains 'frozen test changed' "$ERR")"

# G20
reset_case
mark
edit_calc 1
set_rc 1
run_gate "$INACT" --stop
check "G20 red: exit" 2 "$RC"
echo 'class Calc {}' > "$R/src/main/java/app/Calc.java"
run_gate "$ACT" --stop
check "G20 reverted: exit" 0 "$RC"
check "G20 reverted: stdout" "" "$OUT"

# G21
reset_case
if command -v timeout >/dev/null 2>&1; then
  sed -E 's/^QUICK_TIMEOUT=[0-9]+/QUICK_TIMEOUT=1/' "$R/scripts/agent/config.sh" > "$SANDBOX/cfg-timeout.sh"
  mark
  edit_calc 1
  STUB_VERIFY="$STUBS/sleep-stub.sh" AGENT_CONFIG="$SANDBOX/cfg-timeout.sh" run_gate "$INACT" --stop
  check "G21 timeout: exit" 2 "$RC"
  check "G21 timeout: message" 1 "$(contains 'ran longer than' "$ERR")"
else
  echo "SKIP G21: timeout is not installed"
fi

# G22
reset_case
mark
edit_calc 1
run_gate 'not json' --stop
check "G22 bad JSON: exit" 0 "$RC"
check "G22 bad JSON: handled as not active, stub called" 1 "$(calls)"

# G23
reset_case
mark
edit_calc 1
AGENT_CONFIG=/nonexistent run_gate "$INACT" --stop
check "G23 missing config fails open" 0 "$RC"

# G24
reset_case
o="$(bash "$GATE" --mark --agy)"
check "G24 agy mark prints {}" "{}" "$o"
edit_calc 1
set_rc 1
run_gate "$INACT" --stop --agy
check "G24 agy block: exit" 0 "$RC"
check "G24 agy block: decision" continue "$(jqo .decision)"
check "G24 agy block: reason" 1 "$(jqo 'if (.reason // "") != "" then 1 else 0 end')"
run_gate '{"continuationActive":true}' --stop --agy
check "G24 continuationActive read as active: exit" 0 "$RC"
check "G24 continuationActive read as active: decision" stop "$(jqo .decision)"
check "G24 continuationActive read as active: reason" 1 "$(jqo 'if (.reason // "") != "" then 1 else 0 end')"
# the shape agy 1.5.25 really sends: continuationActive stays false, executionNum counts the stops
reset_case
bash "$GATE" --mark --agy >/dev/null
edit_calc 1
set_rc 1
run_gate '{"hookEventName":"Stop","continuationActive":false,"executionNum":0}' --stop --agy
check "G24b agy first stop of a red turn: continue" continue "$(jqo .decision)"
bash "$GATE" --mark --agy >/dev/null
run_gate '{"hookEventName":"Stop","continuationActive":false,"executionNum":1}' --stop --agy
check "G24b agy second stop, same tree: stop" stop "$(jqo .decision)"
check "G24b agy second stop, same tree: warning" 1 "$(jqo 'if (.reason // "") | startswith("GATE: the turn ended with open problems") then 1 else 0 end')"
check "G24b agy second stop, same tree: red kept" 1 "$([ -f "$SD/red" ] && echo 1 || echo 0)"
reset_case
bash "$GATE" --mark --agy >/dev/null
set_rc 1
n=0
for i in 1 2 3 4; do
  edit_calc "$i"
  bash "$GATE" --mark --agy >/dev/null
  run_gate "{\"continuationActive\":false,\"executionNum\":$((i - 1))}" --stop --agy
  [ "$(jqo .decision)" = continue ] && n=$((n + 1))
done
check "G24c agy: MAX_RED blocks, then the gate gives up" 3 "$n"
check "G24c agy: the last answer is stop" stop "$(jqo .decision)"
reset_case
mark
echo 'notes' >> "$R/README.md"
run_gate "$INACT" --stop --agy
check "G24 agy allow: exit" 0 "$RC"
check "G24 agy allow: decision" stop "$(jqo .decision)"

# G25
glog="$(cat "$SD/gate.log")"
check "G25 log has block" 1 "$(contains ' block' "$glog")"
check "G25 log has green" 1 "$(contains ' green' "$glog")"
check "G25 log has give-up" 1 "$(contains ' give-up' "$glog")"

# G26 narrow stamp
EMPTYTREE=4b825dc642cb6eb9a060e54bf8d69288fbee4904
reset_case
mark
T0="$(cur_tree)"
edit_calc 1
printf '%s\n%s\n' "$(cur_tree)" "$EMPTYTREE" > "$SD/green"
run_gate "$INACT" --stop
check "G26 narrow stamp: exit" 0 "$RC"
check "G26 narrow stamp: stub called" 1 "$(calls)"
reset_case
mark
edit_calc 1
printf '%s\nfull\n' "$(cur_tree)" > "$SD/green"
run_gate "$INACT" --stop
check "G26 full stamp: stub not called" 0 "$(calls)"
reset_case
mark
T0="$(cur_tree)"
edit_calc 1
printf '%s\n%s\n' "$(cur_tree)" "$T0" > "$SD/green"
run_gate "$INACT" --stop
check "G26 stamp from baseline: stub not called" 0 "$(calls)"

# G27 red stays across turns
reset_case
T0="$(cur_tree)"
mark
edit_calc 1
set_rc 1
run_gate "$INACT" --stop
check "G27 turn 1 block" 2 "$RC"
run_gate "$ACT" --stop
check "G27 turn 1 give up: exit" 0 "$RC"
check "G27 turn 1 give up: warning" 1 "$(contains 'GATE:' "$(jqo .systemMessage)")"
check "G27 red line 1 is current tree" "$(cur_tree)" "$(sed -n 1p "$SD/red")"
check "G27 red line 2 is the first baseline" "$T0" "$(sed -n 2p "$SD/red")"
check "G27 baseline gone" gone "$(present "$SD/baseline")"
n="$(calls)"
mark
echo 'notes' >> "$R/README.md"
run_gate "$INACT" --stop
check "G27 turn 2: exit" 0 "$RC"
check "G27 turn 2: no output" "" "$OUT$ERR"
check "G27 turn 2: stub not called" "$n" "$(calls)"
check "G27 turn 2: red kept" present "$(present "$SD/red")"
mark
echo 'class Other {}' > "$R/src/main/java/app/Other.java"
set_rc 0
run_gate "$INACT" --stop
check "G27 turn 3: exit" 0 "$RC"
check "G27 turn 3: no output" "" "$OUT$ERR"
check "G27 turn 3: verified from the first baseline" "--gate $T0" "$(tail -n 1 "$STUBS/argl")"
check "G27 turn 3: red gone" gone "$(present "$SD/red")"
check "G27 turn 3: green line 2" "$T0" "$(sed -n 2p "$SD/green")"

# G28 after a give-up, a full stamp clears red
reset_case
mark
edit_calc 1
set_rc 1
run_gate "$INACT" --stop
run_gate "$ACT" --stop
printf '%s\nfull\n' "$(cur_tree)" > "$SD/green"
mark
run_gate "$INACT" --stop
check "G28 exit" 0 "$RC"
check "G28 no output" "" "$OUT$ERR"
check "G28 red gone" gone "$(present "$SD/red")"

# G29 broken baseline
reset_case
printf '%s\n%s\n' 0123456789012345678901234567890123456789 "$(git -C "$R" rev-parse HEAD)" > "$SD/baseline"
edit_calc 1
run_gate "$INACT" --stop
check "G29 exit" 0 "$RC"
check "G29 baseline gone" gone "$(present "$SD/baseline")"
check "G29 stub not called" 0 "$(calls)"

# G30 block message
reset_case
mark
edit_calc 1
set_rc 1
run_gate "$INACT" --stop
check "G30 block message" 1 "$(contains 'Restore only what you changed yourself' "$ERR")"

# G31 monorepo: BUILD_DIR=be, only changes inside it start a build
mkcfg() { # mkcfg <file> <build dir>: the sandbox settings with another BUILD_DIR and a log under it
  printf '%s\n' ". \"$R/scripts/agent/config.sh\"" "BUILD_DIR=$2" "LOG=$2/target/agent-verify.log" > "$1"
}
mkcfg "$SANDBOX/cfg-be.sh" be
reset_case
mark
edit_calc 1
mkdir -p "$R/mobile/android/app"
echo 'plugins {}' > "$R/mobile/android/app/build.gradle"
AGENT_CONFIG="$SANDBOX/cfg-be.sh" run_gate "$INACT" --stop
check "G31 change outside the build folder: exit" 0 "$RC"
check "G31 change outside the build folder: no output" "" "$OUT$ERR"
check "G31 change outside the build folder: no build" 0 "$(calls)"

reset_case
mark
mkdir -p "$R/be/src/main/java/app"
echo 'class Svc {}' > "$R/be/src/main/java/app/Svc.java"
AGENT_CONFIG="$SANDBOX/cfg-be.sh" run_gate "$INACT" --stop
check "G31 change inside the build folder: exit" 0 "$RC"
check "G31 change inside the build folder: build runs" 1 "$(calls)"

# G32 BUILD_DIR=. (the default) keeps the old behaviour
reset_case
mark
edit_calc 1
run_gate "$INACT" --stop
check "G32 default build folder: build runs" 1 "$(calls)"

# --- gate ci
ci_branch() {
  reset_case
  git -C "$R" checkout -q -b feat
}
ci_run() {
  OUT="$(bash "$GATE" --ci --base "$1" 2>&1)"
  RC=$?
}

ci_branch
echo 'class Prod {}' > "$R/src/main/java/app/Prod.java"
echo 'class ProdTest {}' > "$R/src/test/java/app/ProdTest.java"
git -C "$R" add -A && git -C "$R" commit -qm c1
ci_run "$MAINB"
check "C1 exit" 0 "$RC"
check "C1 summary" 1 "$(contains '0 errors' "$OUT")"

ci_branch
echo 'alter table t add c int;' >> "$R/src/main/resources/db/migration/V1__init.sql"
git -C "$R" commit -qam c2
ci_run "$MAINB"
check "C2 exit" 1 "$RC"
check "C2 message" 1 "$(contains 'ERROR frozen file changed' "$OUT")"

ci_branch
echo '@Ignore' >> "$R/$T"
git -C "$R" commit -qam c3
ci_run "$MAINB"
check "C3 exit" 1 "$RC"
check "C3 message" 1 "$(contains 'ERROR new skip marker' "$OUT")"

ci_branch
echo '// more' >> "$R/$T"
git -C "$R" commit -qam c4
ci_run "$MAINB"
check "C4 exit" 0 "$RC"
check "C4 warning" 1 "$(contains 'WARNING committed test changed' "$OUT")"

ci_run no-such-ref
check "C5 unknown base ref" 1 "$RC"
reset_case

# --- verify
run_verify() { # run_verify <args...>: sets RC, OUT, ERR
  local o="$SANDBOX/out" e="$SANDBOX/err"
  AGENT_MVN="$STUBS/build-stub.sh" AGENT_GRADLE="$STUBS/build-stub.sh" bash "$VER" "$@" >"$o" 2>"$e"
  RC=$?
  OUT="$(cat "$o")"
  ERR="$(cat "$e")"
}
last_line() { printf '%s\n' "$OUT" | tail -n 1; }
args() { cat "$STUBS/args" 2>/dev/null; }

reset_case
edit_calc 1
run_verify
A="$(args)"
check "V1 test goal" 1 "$(contains 'test -Dtest=' "$A")"
check "V1 CalcTest and CalcSpec" 1 "$(contains '-Dtest=CalcTest,CalcSpec' "$A")"
check "V1 failIfNoSpecifiedTests" 1 "$(contains '-Dsurefire.failIfNoSpecifiedTests=false' "$A")"

reset_case
echo 'notes' >> "$R/README.md"
run_verify
A="$(args)"
check "V2 compile only" 1 "$(contains 'test-compile' "$A")"
check "V2 no -Dtest" 0 "$(contains '-Dtest' "$A")"

reset_case
run_verify 'CalcTest#addsNumbers'
check "V3 filter" 1 "$(contains '-Dtest=CalcTest#addsNumbers' "$(args)")"

reset_case
run_verify --full
check "V4 full" 1 "$(contains 'verify' "$(args)")"

reset_case
echo 3 > "$STUBS/mrc"
edit_calc 1
run_verify
check "V5 exit passed on" 3 "$RC"
check "V5 last line" 1 "$(contains 'VERIFY FAILED exit=3' "$(last_line)")"
check "V5 green not written" gone "$(present "$SD/green")"

reset_case
edit_calc 1
run_verify
check "V6 exit" 0 "$RC"
check "V6 last line" "VERIFY ok" "$(last_line | cut -c1-9)"
check "V6 green is tree id" "$(cur_tree)" "$(sed -n 1p "$SD/green")"
reset_case
run_verify CalcTest
check "V6 filter exit" 0 "$RC"
check "V6 filter does not write green" gone "$(present "$SD/green")"

reset_case
tree0="$(cur_tree)"
edit_calc 1
tree1="$(cur_tree)"
echo 'notes' >> "$R/README.md"
run_verify --gate "$tree1"
check "V7 since tree1: compile only" 1 "$(contains 'test-compile' "$(args)")"
check "V7 since tree1: no -Dtest" 0 "$(contains '-Dtest' "$(args)")"
run_verify --gate "$tree0"
check "V7 since tree0: CalcTest" 1 "$(contains '-Dtest=CalcTest,CalcSpec' "$(args)")"

reset_case
sed -E 's/^BUILD=maven/BUILD=gradle/' "$R/scripts/agent/config.sh" > "$SANDBOX/cfg-gradle.sh"
edit_calc 1
AGENT_CONFIG="$SANDBOX/cfg-gradle.sh" run_verify
check "V8 gradle tests" "-q test --tests CalcTest --tests CalcSpec" "$(args)"
reset_case
echo 'notes' >> "$R/README.md"
AGENT_CONFIG="$SANDBOX/cfg-gradle.sh" run_verify
check "V8 gradle compile only" "-q testClasses" "$(args)"
AGENT_CONFIG="$SANDBOX/cfg-gradle.sh" run_verify 'CalcTest#addsNumbers'
check "V8 gradle one method" "-q test --tests CalcTest.addsNumbers" "$(args)"

reset_case
edit_calc 1
run_verify
check "V9 NOISE not on stdout" 0 "$(contains NOISE "$OUT")"
check "V9 NOISE in the log" 1 "$(contains NOISE "$(cat "$R/target/agent-verify.log" 2>/dev/null)")"

reset_case
echo '// more' >> "$R/src/test/groovy/app/CalcSpec.groovy"
run_verify
check "V10 changed spec" 1 "$(contains '-Dtest=CalcSpec' "$(args)")"

# V11 suffixes
reset_case
echo 'class CalcIT {}' > "$R/src/test/java/app/CalcIT.java"
edit_calc 1
run_verify
A="$(args)"
check "V11 default has CalcTest" 1 "$(contains 'CalcTest' "$A")"
check "V11 default has CalcSpec" 1 "$(contains 'CalcSpec' "$A")"
check "V11 default has no CalcIT" 0 "$(contains 'CalcIT' "$A")"
sed -E "s/^TEST_SUFFIXES=.*/TEST_SUFFIXES='Test Tests Spec IT'/" "$R/scripts/agent/config.sh" > "$SANDBOX/cfg-it.sh"
AGENT_CONFIG="$SANDBOX/cfg-it.sh" run_verify
check "V11 with IT has CalcIT" 1 "$(contains 'CalcIT' "$(args)")"

# V12 stamp line 2
reset_case
edit_calc 1
run_verify
check "V12 quick covers HEAD tree" "$(git -C "$R" rev-parse 'HEAD^{tree}')" "$(sed -n 2p "$SD/green")"
reset_case
run_verify --full
check "V12 full" full "$(sed -n 2p "$SD/green")"
reset_case
tree0="$(cur_tree)"
edit_calc 1
run_verify --gate "$tree0"
check "V12 gate covers its tree" "$tree0" "$(sed -n 2p "$SD/green")"
reset_case
run_verify CalcTest
check "V12 filter no stamp" gone "$(present "$SD/green")"

# V13 a failed build: the failing test is shown, the build tool's fixed footer is not
reset_case
printf '%s\n' '[ERROR]   CalcTest.addsNumbers:10 expected: <5> but was: <-1>' '[ERROR] -> [Help 1]' '[ERROR] ' \
  '[ERROR] Re-run Maven using the -X switch to enable full debug logging.' > "$STUBS/mout"
echo 1 > "$STUBS/mrc"
edit_calc 1
run_verify
check "V13 keeps the failing test" 1 "$(contains 'CalcTest.addsNumbers:10' "$OUT")"
check "V13 drops the footer" 0 "$(contains 'Re-run Maven' "$OUT")"
check "V13 the log keeps everything" 1 "$(contains 'Re-run Maven' "$(cat "$R/target/agent-verify.log" 2>/dev/null)")"

# V14 the last line says how many tests ran; a named test that did not run is a failure
reset_case
run_verify CalcTest
check "V14 ran count on the last line" 1 "$(contains ' ran=2 ' "$(last_line)")"
rm -f "$STUBS/mtests"
run_verify CalkTest
check "V14 typo in the name: exit" 3 "$RC"
check "V14 typo in the name: last line" 1 "$(contains 'VERIFY FAILED exit=3' "$(last_line)")"
check "V14 typo in the name: reason" 1 "$(contains 'no test ran' "$OUT")"
edit_calc 1
run_verify
check "V14 quick check with no report: exit" 0 "$RC"
check "V14 quick check with no report: ran=0" 1 "$(contains ' ran=0 ' "$(last_line)")"
AGENT_CONFIG="$SANDBOX/cfg-gradle.sh" run_verify CalcTest
check "V14 gradle, nothing new ran: exit" 0 "$RC"
check "V14 gradle, nothing new ran: label" 1 "$(contains ' ran=up-to-date ' "$(last_line)")"

# V15 a failed build names the failing test from the report, also when the build tool prints no name
reset_case
printf '%s\n' '<testsuite name="app.CalcTest" tests="2" failures="1">' \
  '  <testcase name="addsNumbers()" classname="app.CalcTest" time="0.01">' \
  '    <failure message="expected: &lt;5&gt; but was: &lt;-1&gt;" type="org.opentest4j.AssertionFailedError">trace' \
  '    </failure>' '  </testcase>' \
  '  <testcase name="subtractsNumbers()" classname="app.CalcTest" time="0.01"/>' '</testsuite>' > "$STUBS/mxml"
echo 1 > "$STUBS/mrc"
edit_calc 1
run_verify
check "V15 names the failing test" 1 "$(contains 'FAILED app.CalcTest.addsNumbers(): expected: <5> but was: <-1>' "$OUT")"
check "V15 does not name the passing test" 0 "$(contains 'subtractsNumbers' "$OUT")"
check "V15 exit code stays the build's" 1 "$RC"
# a Spock message: line breaks and quotes arrive as XML entities
reset_case
printf '%s\n' '<testsuite name="app.CalcSpec" tests="1" failures="1">' \
  '  <testcase name="adds &quot;two&quot; numbers" classname="app.CalcSpec" time="0.01">' \
  '    <failure message="Condition not satisfied:&#10;&#10;a &amp; b == 5&#10;|   false" type="x">trace' \
  '    </failure>' '  </testcase>' '</testsuite>' > "$STUBS/mxml"
echo 1 > "$STUBS/mrc"
edit_calc 1
run_verify
check "V15 entities become plain text" 1 "$(contains 'FAILED app.CalcSpec.adds "two" numbers: Condition not satisfied: a & b == 5 | false' "$OUT")"
reset_case

# V16 monorepo: the build runs in BUILD_DIR, git and the log stay at the repo root
mkbe() { mkdir -p "$R/be/src/main/java/app" "$R/be/src/test/java/app"; echo 'class SvcTest {}' > "$R/be/src/test/java/app/SvcTest.java"; }
reset_case
mkbe
echo 'class Svc { int v; }' > "$R/be/src/main/java/app/Svc.java"
AGENT_CONFIG="$SANDBOX/cfg-be.sh" run_verify
check "V16 exit" 0 "$RC"
check "V16 build tool runs in the build folder" "$R/be" "$(cat "$STUBS/pwd" 2>/dev/null)"
check "V16 changed class in the build folder selects its test" 1 "$(contains '-Dtest=SvcTest' "$(args)")"
check "V16 log lands under the repo root" 1 "$(contains NOISE "$(cat "$R/be/target/agent-verify.log" 2>/dev/null)")"
check "V16 report in the build folder is counted" 1 "$(contains ' ran=2 ' "$(last_line)")"
check "V16 green stamp is written" "$(cur_tree)" "$(sed -n 1p "$SD/green")"
echo 1 > "$STUBS/mrc"
AGENT_CONFIG="$SANDBOX/cfg-be.sh" run_verify
check "V16 failure: exit" 1 "$RC"
check "V16 failure: last line has the configured log" "VERIFY FAILED exit=1 mode=quick log=be/target/agent-verify.log" "$(last_line)"

# V17 related tests count only inside the build folder
reset_case
mkbe
git -C "$R" add -A && git -C "$R" commit -qm be   # the test is committed: only the changed class counts
echo 'class Svc {}' > "$R/src/main/java/app/Svc.java"
edit_calc 1
AGENT_CONFIG="$SANDBOX/cfg-be.sh" run_verify
check "V17 class outside the build folder selects no test" 1 "$(contains 'test-compile' "$(args)")"
check "V17 class outside: no -Dtest" 0 "$(contains '-Dtest' "$(args)")"
reset_case
mkdir -p "$R/be/src/main/java/app"
echo 'class Calc {}' > "$R/be/src/main/java/app/Calc.java"
AGENT_CONFIG="$SANDBOX/cfg-be.sh" run_verify
check "V17 test outside the build folder is not a candidate" 0 "$(contains '-Dtest' "$(args)")"

# V18 the wrapper is looked up in the build folder
reset_case
mkbe
printf '%s\n' '#!/bin/sh' "echo wrapper > \"$STUBS/wrap\"" 'exit 0' > "$R/be/mvnw"
chmod +x "$R/be/mvnw"
echo 'class Svc { int v; }' > "$R/be/src/main/java/app/Svc.java"
AGENT_CONFIG="$SANDBOX/cfg-be.sh" bash "$VER" >/dev/null 2>&1
check "V18 wrapper in the build folder is used" wrapper "$(cat "$STUBS/wrap" 2>/dev/null)"

# V19 a BUILD_DIR that is not a folder inside the repo
reset_case
for bad in nope ../x /tmp; do
  mkcfg "$SANDBOX/cfg-bad.sh" "$bad"
  AGENT_CONFIG="$SANDBOX/cfg-bad.sh" run_verify
  check "V19 BUILD_DIR $bad: exit" 64 "$RC"
  check "V19 BUILD_DIR $bad: message" "verify: BUILD_DIR '$bad' is not a folder inside this repo" "$ERR"
done

# V20 a JAVA_HOME exported in the settings file reaches the build tool
reset_case
printf '%s\n' ". \"$R/scripts/agent/config.sh\"" 'export JAVA_HOME=/opt/jdk-of-this-project' > "$SANDBOX/cfg-jdk.sh"
edit_calc 1
AGENT_CONFIG="$SANDBOX/cfg-jdk.sh" run_verify
check "V20 JAVA_HOME from the settings reaches the build" /opt/jdk-of-this-project "$(cat "$STUBS/jhome" 2>/dev/null)"
reset_case

# --- review
REVIEW="$R/scripts/agent/review.sh"
# The reviewer stub records its arguments and, when the file rwant exists, its stdin.
printf '#!/bin/sh\nd="$(dirname "$0")"\necho "$@" > "$d/rargs"\n[ -f "$d/rwant" ] && cat > "$d/rstdin"\ncat "$d/rout"\nexit "$(cat "$d/rrc")"\n' > "$STUBS/review-stub.sh"
chmod +x "$STUBS/review-stub.sh"

check "R1 nothing to review" "No changes to review." "$(bash "$REVIEW" --dry-run 2>&1)"

edit_calc 9
echo 'class Fresh {}' > "$R/src/main/java/app/Fresh.java"
idx="$(git -C "$R" ls-files -s | cksum)"
o="$(bash "$REVIEW" --dry-run 2>&1)"
check "R2 dry run lists the untracked file" 1 "$(contains 'src/main/java/app/Fresh.java' "$o")"
check "R2 the diff holds the new file" 1 "$(contains 'class Fresh' "$(cat "$R/target/agent-review.diff" 2>/dev/null)")"
check "R2 a new line carries its number in the file" 1 "$(grep -c '^    1 +class Fresh {}$' "$R/target/agent-review.diff" 2>/dev/null)"
check "R2 the prompt has no absolute path" 0 "$(contains "$R" "$(printf '%s\n' "$o" | sed -n '/^Prompt:/,$p')")"

echo LGTM > "$STUBS/rout"
echo 0 > "$STUBS/rrc"
: > "$STUBS/rwant"
o="$(AGENT_CLAUDE="$STUBS/review-stub.sh" bash "$REVIEW" 2>&1)"
check "R3 claude: exit" 0 "$?"
rm -f "$STUBS/rwant"
check "R3 claude: answer" LGTM "$o"
check "R3 claude: read-only mode" 1 "$(contains '--permission-mode plan' "$(cat "$STUBS/rargs")")"
check "R3 claude: the diff travels on stdin" 1 "$(contains 'class Fresh' "$(cat "$STUBS/rstdin" 2>/dev/null)")"
check "R3 claude: the prompt names no diff file" 0 "$(contains 'agent-review' "$(cat "$STUBS/rargs")")"
check "R3 the real index is untouched" "$idx" "$(git -C "$R" ls-files -s | cksum)"

echo 'bug in Calc (https://vertexaisearch.example/x) end' > "$STUBS/rout"
echo 3 > "$STUBS/rrc"
o="$(AGENT_AGY="$STUBS/review-stub.sh" bash "$REVIEW" --reviewer agy 2>&1)"
check "R4 agy: exit code passed on" 3 "$?"
check "R4 agy: link removed" 0 "$(contains vertexaisearch "$o")"
check "R4 agy: sandbox" 1 "$(contains '--sandbox' "$(cat "$STUBS/rargs")")"
check "R4 agy: the diff travels inside the prompt" 1 "$(contains 'class Fresh' "$(cat "$STUBS/rargs")")"

: > "$STUBS/rout"
echo 0 > "$STUBS/rrc"
o="$(AGENT_AGY="$STUBS/review-stub.sh" bash "$REVIEW" --reviewer agy 2>&1)"
check "R5 an empty answer is a failure" 1 "$?"
check "R5 an empty answer: message" 1 "$(contains 'returned no text' "$o")"

# a spec file travels with the diff and comes before it; the prompt says so
echo 'The sum must be exact.' > "$SANDBOX/spec.md"
echo LGTM > "$STUBS/rout"
: > "$STUBS/rwant"
AGENT_CLAUDE="$STUBS/review-stub.sh" bash "$REVIEW" "$SANDBOX/spec.md" >/dev/null 2>&1
rm -f "$STUBS/rwant"
o="$(cat "$STUBS/rstdin" 2>/dev/null)"
check "R6 claude: the spec travels on stdin, before the diff" 1 "$(contains 'The sum must be exact.' "${o%%--- DIFF ---*}")"
check "R6 claude: the diff follows the spec" 1 "$(contains 'class Fresh' "${o#*--- DIFF ---}")"
check "R6 claude: the prompt points at the spec" 1 "$(contains 'read the spec first' "$(cat "$STUBS/rargs")")"
AGENT_AGY="$STUBS/review-stub.sh" bash "$REVIEW" --reviewer agy "$SANDBOX/spec.md" >/dev/null 2>&1
check "R6 agy: the spec travels inside the prompt" 1 "$(contains 'The sum must be exact.' "$(cat "$STUBS/rargs")")"
bash "$REVIEW" "$SANDBOX/no-such-spec.md" >/dev/null 2>&1
check "R6 a missing spec file is an error" 64 "$?"

# line numbers: a hunk that starts below line 1, a changed line, a removed line, the lines after it
reset_case
L="$R/src/main/java/app/Long.java"
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do echo "// line $i"; done > "$L"
git -C "$R" add -A && git -C "$R" commit -q -m long
for i in 1 2 3 4 "5 changed" 6 7 8 10 11 12; do echo "// line $i"; done > "$L"
bash "$REVIEW" --dry-run >/dev/null 2>&1
o="$(cat "$R/target/agent-review.diff" 2>/dev/null)"
check "R7 the hunk starts at its line in the file" 1 "$(contains '    2  // line 2' "$o")"
check "R7 a changed line carries its new number" 1 "$(contains '    5 +// line 5 changed' "$o")"
check "R7 a removed line carries no number" 1 "$(contains '      -// line 9' "$o")"
check "R7 the line after a removed one" 1 "$(contains '    9  // line 10' "$o")"
reset_case

echo "$PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
