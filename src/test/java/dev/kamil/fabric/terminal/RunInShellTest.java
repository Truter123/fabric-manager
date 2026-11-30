package dev.kamil.fabric.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class RunInShellTest {

    @Test
    void claudeBashCallBecomesItsCommand() {
        assertEquals("git status", TerminalTab.scriptToRun("⏺ Bash(git status)"));
    }

    @Test
    void promptGoesAndEveryLineEndsInCr() {
        assertEquals("cd /tmp\rls", TerminalTab.scriptToRun("$ cd /tmp\n$ ls\n"));
    }

    @Test
    void blankSelectionRunsNothing() {
        assertEquals("", TerminalTab.scriptToRun("  \n "));
    }

    @Test
    void escapeCannotReachTheShell() {
        assertEquals("[31mrm", TerminalTab.scriptToRun("\u001b[31mrm"));
    }
}
