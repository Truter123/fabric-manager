# Agent rules

## Commands
- Check your work: `./scripts/agent/verify.sh` (compiles and runs the tests of the files you changed)
- One test class: `./scripts/agent/verify.sh CalcTest`. One method: `./scripts/agent/verify.sh 'CalcTest#addsNumbers'`. One Spock feature: `./scripts/agent/verify.sh 'CalcSpec#adds two numbers'`
- Whole build, only when asked: `./scripts/agent/verify.sh --full`
- The last line is `VERIFY ok ... ran=<tests>` or `VERIFY FAILED exit=<code> ... log=<path>`. Read the log; do not run the build again to see more. Never pipe a build into `tail`, `head` or `grep`: the exit code is lost.

## Rules (hooks and CI enforce 1-3)
1. Committed tests, applied migrations and `scripts/agent/` are frozen. Fix the production code. If a test contradicts the spec, STOP and tell the human.
2. No new `@Ignore`, `@Disabled` or `@PendingFeature`. Do not delete or weaken assertions.
3. A turn that changed production code ends only when `verify.sh` is green. The Stop gate checks this. Never write "tests pass" yourself: quote the last line of `verify.sh`.
4. After 2 failed fixes of the same error, stop and report: what you tried, the exact error, two hypotheses.
5. No stubs in production code: no `return null`, hard-coded results, empty `catch` or `TODO`.

## Traps (at most 7 lines)
- none yet

## Compact Instructions
Keep: the goal, the files changed, the names of failing tests, the hypotheses already ruled out.
