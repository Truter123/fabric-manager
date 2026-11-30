package dev.kamil.fabric.claude;

import dev.kamil.fabric.terminal.TerminalTab;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClaudeEventsTest {

    @Test
    void hooksJsonHasEveryEventWithItsState() {
        var json = ClaudeEvents.hooksJson();
        for (var event : new String[]{"UserPromptSubmit", "PostToolUse", "Stop", "StopFailure",
                "PermissionRequest", "PreToolUse", "Notification"}) {
            assertTrue(json.contains("\"" + event + "\":["), event);
        }
        for (var state : new String[]{"working", "done", "error", "waiting"}) {
            assertTrue(json.contains("printf '" + state + "\\\\n'"), state);
        }
        assertTrue(json.contains("\"matcher\":\"AskUserQuestion|ExitPlanMode\""));
        assertTrue(json.contains("\"matcher\":\"elicitation_dialog\""));
        assertTrue(json.contains("[ -n \\\"$FABRIC_EVENTS\\\" ]"));
    }

    @Test
    void hooksJsonIsBalanced() {
        var json = ClaudeEvents.hooksJson();
        int depth = 0;
        boolean inString = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
                assertTrue(depth >= 0);
            }
        }
        assertEquals(0, depth);
        assertTrue(!inString);
    }

    @Test
    void installWritesBothFiles(@TempDir Path dir) throws Exception {
        ClaudeEvents.installPlugin(dir);
        assertTrue(Files.readString(dir.resolve(".claude-plugin/plugin.json")).contains("fabric-notify"));
        assertEquals(ClaudeEvents.hooksJson(), Files.readString(dir.resolve("hooks/hooks.json")));
    }

    @Test
    void parsesStates() {
        assertEquals(TerminalTab.Activity.WORKING, ClaudeEvents.parse("working"));
        assertEquals(TerminalTab.Activity.WAITING, ClaudeEvents.parse("waiting"));
        assertEquals(TerminalTab.Activity.DONE, ClaudeEvents.parse("done\n"));
        assertEquals(TerminalTab.Activity.ERROR, ClaudeEvents.parse("error"));
        assertNull(ClaudeEvents.parse("garbage"));
        assertNull(ClaudeEvents.parse(""));
        assertNull(ClaudeEvents.parse(null));
    }

    @Test
    void lastLineSkipsBlankLines() {
        assertEquals("done", ClaudeEvents.lastLine("working\ndone\n\n"));
        assertNull(ClaudeEvents.lastLine("\n"));
    }

    @Test
    void eventsDirFollowsRuntimeDir() {
        var home = Path.of("/home/me");
        assertEquals(Path.of("/run/user/1/fabric-manager/events"), ClaudeEvents.eventsDir("/run/user/1", home));
        assertEquals(home.resolve(".cache/fabric-manager/events"), ClaudeEvents.eventsDir(null, home));
    }

    @Test
    void clearStaleRemovesOldFilesButKeepsLiveAndRecentOnes(@TempDir Path dir) throws Exception {
        var dayAgo = java.nio.file.attribute.FileTime.from(java.time.Instant.now().minus(java.time.Duration.ofHours(25)));
        Files.writeString(dir.resolve("old"), "done\n");
        Files.setLastModifiedTime(dir.resolve("old"), dayAgo);
        Files.writeString(dir.resolve("live"), "working\n");
        Files.setLastModifiedTime(dir.resolve("live"), dayAgo);
        Files.writeString(dir.resolve("other-instance"), "working\n");
        Files.createDirectory(dir.resolve("sub"));
        ClaudeEvents.clearStale(dir, java.util.Set.of("live"));
        assertTrue(Files.notExists(dir.resolve("old")));
        assertTrue(Files.exists(dir.resolve("live")));
        assertTrue(Files.exists(dir.resolve("other-instance")));
        assertTrue(Files.isDirectory(dir.resolve("sub")));
    }

    @Test
    void hooksJsonHasFeedHooksBesideTheActivityHooks() throws Exception {
        var hooks = new com.fasterxml.jackson.databind.ObjectMapper().readTree(ClaudeEvents.hooksJson()).get("hooks");
        for (var event : new String[]{"PreToolUse", "PostToolUse", "PostToolUseFailure", "SubagentStart",
                "SubagentStop", "UserPromptSubmit", "Stop"}) {
            boolean feed = false;
            for (var group : hooks.get(event)) {
                for (var hook : group.get("hooks")) {
                    if (hook.get("command").asText().contains("$FABRIC_SESSION.feed")) {
                        feed = true;
                        assertTrue(!group.has("matcher"), event + " feed has no matcher");
                    }
                }
            }
            assertTrue(feed, event + " feed hook");
        }
        // the state-word entries are as before
        assertEquals(2, hooks.get("PreToolUse").size());
        assertEquals("AskUserQuestion|ExitPlanMode", hooks.get("PreToolUse").get(0).get("matcher").asText());
        assertTrue(hooks.get("PreToolUse").get(0).get("hooks").get(0).get("command").asText()
                .contains("printf 'waiting\\n'"));
        assertTrue(hooks.get("Stop").get(0).get("hooks").get(0).get("command").asText().contains("printf 'done\\n'"));
        assertTrue(hooks.get("PostToolUse").get(0).get("hooks").get(0).get("command").asText()
                .contains("printf 'working\\n'"));
        assertTrue(!hooks.get("Stop").get(0).get("hooks").get(0).has("async"));
    }

    @Test
    void watcherSendsFeedLinesAsFeedLinesNotActivity(@TempDir Path dir) throws Exception {
        dev.kamil.fabric.FxHarness.start();
        var received = new java.util.concurrent.LinkedBlockingQueue<java.util.List<ClaudeEvents.Event>>();
        try (var watcher = ClaudeEvents.Watcher.start(dir, (session, events) -> received.add(events))) {
            Files.writeString(dir.resolve("s1.transcript"), "/t/s1.jsonl\n");
            Files.writeString(dir.resolve("s1.feed"), "{\"hook_event_name\":\"Stop\"}\n");
            var events = received.poll(10, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(1, events.size());
            var batch = (ClaudeEvents.FeedBatch) events.get(0);
            assertEquals("s1", batch.session());
            assertEquals(1, batch.events().size());
            assertEquals("Stop", batch.events().get(0).event());
            assertTrue(batch.at() > 0);
            assertNull(received.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS));
        }
    }

    @Test
    void feedOffsetsSkipLinesWrittenBeforeTheStart(@TempDir Path dir) throws Exception {
        var file = dir.resolve("x.feed");
        Files.writeString(file, "{\"a\":1}\n{\"a\":2}\n{\"a\":3}\n");
        Files.writeString(dir.resolve("x"), "working\n");
        var offsets = ClaudeEvents.Watcher.feedOffsets(dir);
        assertEquals(java.util.Map.of(file, Files.size(file)), offsets);
        Files.writeString(file, "{\"a\":4}\n", java.nio.file.StandardOpenOption.APPEND);
        assertEquals(java.util.List.of("{\"a\":4}"), ClaudeEvents.readNew(file, offsets.get(file)).lines());
    }

    @Test
    void truncateIfDrainedKeepsLinesAppendedAfterTheRead(@TempDir Path dir) throws Exception {
        var file = dir.resolve("x.feed");
        Files.writeString(file, "aaaa\nbbbb\n");
        long readOffset = Files.size(file);
        Files.writeString(file, "late\n", java.nio.file.StandardOpenOption.APPEND);
        assertFalse(ClaudeEvents.Watcher.truncateIfDrained(file, readOffset, 5));
        assertEquals("aaaa\nbbbb\nlate\n", Files.readString(file));
        assertEquals(java.util.List.of("late"), ClaudeEvents.readNew(file, readOffset).lines());
    }

    @Test
    void truncateIfDrainedEmptiesAFullyReadFileOverTheLimit(@TempDir Path dir) throws Exception {
        var file = dir.resolve("x.feed");
        Files.writeString(file, "aaaa\nbbbb\n");
        assertTrue(ClaudeEvents.Watcher.truncateIfDrained(file, Files.size(file), 5));
        assertEquals(0, Files.size(file));
    }

    @Test
    void truncateIfDrainedLeavesASmallFileAlone(@TempDir Path dir) throws Exception {
        var file = dir.resolve("x.feed");
        Files.writeString(file, "aaaa\n");
        assertFalse(ClaudeEvents.Watcher.truncateIfDrained(file, Files.size(file), 100));
        assertEquals("aaaa\n", Files.readString(file));
    }

    @Test
    void parsesActivityLines() {
        assertEquals(new ClaudeEvents.ActivityChanged(TerminalTab.Activity.DONE), ClaudeEvents.parseLine("done"));
    }

    @Test
    void parseLineRejectsGarbage() {
        assertNull(ClaudeEvents.parseLine(null));
        assertNull(ClaudeEvents.parseLine(""));
        assertNull(ClaudeEvents.parseLine("garbage"));
    }

    @Test
    void readNewKeepsPartialLastLineAndHandlesTruncation(@TempDir Path dir) throws Exception {
        var file = dir.resolve("s");
        Files.writeString(file, "working\ndo");
        var first = ClaudeEvents.readNew(file, 0);
        assertEquals(java.util.List.of("working"), first.lines());
        assertEquals(8, first.offset());
        Files.writeString(file, "working\ndone\nerror\n");
        var second = ClaudeEvents.readNew(file, first.offset());
        assertEquals(java.util.List.of("done", "error"), second.lines());
        Files.writeString(file, "waiting\n");
        var third = ClaudeEvents.readNew(file, second.offset());
        assertEquals(java.util.List.of("waiting"), third.lines());
        assertEquals(java.util.List.of(), ClaudeEvents.readNew(file, third.offset()).lines());
    }
}
