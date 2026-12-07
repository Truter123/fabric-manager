# Agent harness: project settings. The only file you edit per project.
# Patterns are bash extended regular expressions, matched against repo-relative paths.

BUILD=gradle                 # maven | gradle
BUILD_DIR=.                  # folder with pom.xml or build.gradle, from the repo root (monorepo: backend)
# export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64   # when the build needs another JDK than your shell has

# Committed tests are frozen for the agent. ALLOW_TEST_EDITS=1 opens them. New tests are allowed.
TEST_RE='(^|/)src/test/'

# Committed files under these paths never change: applied migrations and the harness itself.
MIGRATION_RE='(^|/)src/main/resources/db/(migration|changelog)/'
HARNESS_RE='(^|/)(scripts/agent/|\.claude/settings\.json$|\.agents/hooks\.json$)'
FROZEN_RE="$MIGRATION_RE|$HARNESS_RE"

# The agent never writes these.
SECRET_RE='(^|/)(\.env(\..*)?|[^/]*\.(pem|key|p12|jks)|application-local\.(yml|yaml|properties))$'

# A new line with one of these markers in a test file stops the turn.
SKIP_RE='@Ignore|@IgnoreRest|@IgnoreIf|@PendingFeature|@Disabled'

# Only changes to files like these need a build. Docs and notes do not.
CODE_RE='\.(java|groovy|kt|kts|xml|yml|yaml|properties|sql|gradle)$'

# A changed class X runs the tests named X<suffix>. Integration tests (IT) run in --full and in CI.
TEST_SUFFIXES='Test Tests Spec'

MAX_RED=3                    # red states per turn before the gate gives up with a warning
QUICK_TIMEOUT=240            # seconds for the quick check inside the gate
LOG=build/agent-verify.log   # full build log, from the repo root (gradle: build/agent-verify.log)
REVIEWER=claude              # claude | agy (agy sends the diff to a second vendor)
