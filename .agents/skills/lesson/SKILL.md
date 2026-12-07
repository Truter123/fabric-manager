---
name: lesson
description: Turn a mistake that happened twice into a permanent check. Use at the end of a task, or when the same error, trap or review finding shows up a second time.
---

# Lesson

A lesson that is not a check is only a wish. Take the first option that fits:

1. **A test or an architecture rule** (a Spock spec, a JUnit test, ArchUnit) that fails when the mistake comes back. Write it now.
2. **A pattern in `scripts/agent/config.sh`** (`MIGRATION_RE`, `SKIP_RE`, `SECRET_RE`) when the mistake is "this path or this marker must not change". The harness files are frozen for you: show the human the exact line to add and one new case for `scripts/agent/selftest.sh`.
3. **One line under "Traps" in `AGENTS.md`** when no tool can catch it. The list holds at most 7 lines. To add one, first turn an old line into option 1 or 2, or delete it.

Do not write long text into `AGENTS.md`. Finish with `./scripts/agent/verify.sh`.
