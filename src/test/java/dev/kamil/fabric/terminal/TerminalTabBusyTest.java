package dev.kamil.fabric.terminal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A shell tab counts as running while its shell has a child alive for a while (a dev server, vim, ssh). */
class TerminalTabBusyTest {

    @Test
    void aYoungChildIsNotBusyAndAnOldOneIs() throws Exception {
        var shell = new ProcessBuilder("sh", "-c", "sleep 30; true").start();
        try {
            var end = System.nanoTime() + 10_000_000_000L;
            while (shell.children().findAny().isEmpty() && System.nanoTime() < end) {
                Thread.sleep(25);
            }
            var child = shell.children().findFirst().orElseThrow();
            var start = child.info().startInstant().orElseThrow();
            assertFalse(TerminalTab.hasRunningProgram(shell.toHandle(), start.plusMillis(100)));
            assertTrue(TerminalTab.hasRunningProgram(shell.toHandle(), start.plus(Duration.ofSeconds(2))));
            assertFalse(TerminalTab.hasRunningProgram(child, start.plus(Duration.ofSeconds(2))));
        } finally {
            shell.descendants().forEach(ProcessHandle::destroyForcibly);
            shell.destroyForcibly();
        }
    }

    @Test
    void anUnknownStartCountsAsOldAndAYoungOneDoesNot() {
        var now = Instant.parse("2026-01-01T00:00:10Z");
        assertTrue(TerminalTab.oldEnough(Optional.empty(), now));
        assertFalse(TerminalTab.oldEnough(Optional.of(now.minusMillis(100)), now));
        assertTrue(TerminalTab.oldEnough(Optional.of(now.minusSeconds(2)), now));
    }
}
