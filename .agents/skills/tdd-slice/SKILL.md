---
name: tdd-slice
description: Implement one behaviour change test-first in three phases (RED, GREEN, REFACTOR). Use for a new feature, a behaviour change or a bug fix that needs a failing test first. Not for pure refactors, config or docs.
---

# TDD slice

One slice = one behaviour and a few files. The commands are in `AGENTS.md`.

## RED
1. Write only new test files that describe the behaviour and its edge cases. Do not touch production code.
2. Run `./scripts/agent/verify.sh <TestClass>`. The tests must fail for the right reason: an assertion or a missing method, not a typo in the test.
3. Stop. Show the test names and the failure lines. Ask the human to review and commit the tests. Committed tests are frozen.

## GREEN
1. Write the smallest production change that makes the tests pass.
2. Do not edit committed tests. If a test contradicts the spec, stop and report the conflict.
3. No stubs: no `return null`, hard-coded results, empty `catch` or `TODO`.

## REFACTOR
1. Remove duplication and simplify. The behaviour stays the same.
2. Run `./scripts/agent/verify.sh`.

## Finish
Say what changed in 3 lines and quote the last line of `verify.sh`.
