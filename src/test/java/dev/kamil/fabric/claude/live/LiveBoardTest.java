package dev.kamil.fabric.claude.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.kamil.fabric.claude.live.LiveBoard.Status;
import java.util.List;
import org.junit.jupiter.api.Test;

class LiveBoardTest {

    private static FeedEvent ev(String event, String tool, String id, String agent, String error) {
        return new FeedEvent(event, tool, null, id, agent, error, "s1");
    }

    @Test
    void preThenPostGivesOneOkEntry() {
        var b = new LiveBoard();
        b.accept(ev("PreToolUse", "Read", "t1", null, null), 10);
        assertEquals(1, b.running().size());
        b.accept(ev("PostToolUse", "Read", "t1", null, null), 20);
        assertEquals(1, b.entries().size());
        var e = b.entries().get(0);
        assertEquals(Status.OK, e.status());
        assertEquals(10, e.startedAt());
        assertEquals(20, e.endedAt());
        assertEquals(1, b.counts().get(Stations.FILES));
        assertTrue(b.running().isEmpty());
    }

    @Test
    void preThenFailureGivesErrAndFault() {
        var b = new LiveBoard();
        b.accept(ev("PreToolUse", "Bash", "t1", null, null), 10);
        b.accept(ev("PostToolUseFailure", "Bash", "t1", null, "boom"), 20);
        var e = b.entries().get(0);
        assertEquals(Status.ERR, e.status());
        assertEquals("boom", e.error());
        assertEquals(1, b.faults().get(Stations.SHELL));
    }

    @Test
    void unmatchedPostAndFailureAreIgnored() {
        var b = new LiveBoard();
        b.accept(ev("PostToolUse", "Read", "nope", null, null), 1);
        b.accept(ev("PostToolUseFailure", "Read", "nope", null, "x"), 2);
        assertTrue(b.entries().isEmpty());
        assertTrue(b.faults().isEmpty());
    }

    @Test
    void userPromptClearsFaultsAndAddsYouEntry() {
        var b = new LiveBoard();
        b.accept(ev("PreToolUse", "Bash", "t1", null, null), 10);
        b.accept(ev("PostToolUseFailure", "Bash", "t1", null, "boom"), 20);
        b.accept(ev("UserPromptSubmit", null, null, null, null), 30);
        assertTrue(b.faults().isEmpty());
        var last = b.entries().get(b.entries().size() - 1);
        assertEquals("you", last.tool());
        assertEquals(Stations.YOU, last.station());
        assertEquals(Status.OK, last.status());
    }

    @Test
    void subagentStartStopAddsRemovesAndSettles() {
        var b = new LiveBoard();
        b.accept(ev("SubagentStart", null, null, "a1", null), 1);
        assertTrue(b.runningAgents().contains("a1"));
        b.accept(ev("PreToolUse", "Grep", "t1", "a1", null), 2);
        b.accept(ev("PreToolUse", "Read", "t2", null, null), 3);
        b.accept(ev("SubagentStop", null, null, "a1", null), 4);
        assertTrue(b.runningAgents().isEmpty());
        assertEquals(Status.OK, b.entries().get(0).status());
        assertEquals(Status.RUN, b.entries().get(1).status());
        b.accept(ev("Stop", null, null, null, null), 5);
        assertTrue(b.running().isEmpty());
    }

    @Test
    void runningAgentsKeepLastTwelve() {
        var b = new LiveBoard();
        for (int i = 0; i < 15; i++) {
            b.accept(ev("SubagentStart", null, null, "a" + i, null), i);
        }
        assertEquals(12, b.runningAgents().size());
        assertTrue(b.runningAgents().contains("a14"));
        assertTrue(!b.runningAgents().contains("a0"));
    }

    @Test
    void capIsEightyEntries() {
        var b = new LiveBoard();
        for (int i = 0; i < 100; i++) {
            b.accept(ev("PreToolUse", "Read", "t" + i, null, null), i);
        }
        assertEquals(80, b.entries().size());
        assertEquals("t20", b.entries().get(0).toolUseId());
        assertEquals(100, b.counts().get(Stations.FILES));
        assertThrows(UnsupportedOperationException.class, () -> b.entries().clear());
    }

    @Test
    void brokenLineIsSkipped() {
        var b = new LiveBoard();
        b.acceptLines(List.of("not json", "",
                "{\"hook_event_name\":\"PreToolUse\",\"tool_name\":\"Read\",\"tool_use_id\":\"t1\"}"), 5);
        assertEquals(1, b.entries().size());
    }

    @Test
    void preWithoutPostIsSettledByStop() {
        var b = new LiveBoard();
        b.accept(ev("PreToolUse", "Bash", "t1", null, null), 10);
        b.accept(ev("Stop", null, null, null, null), 20);
        assertTrue(b.running().isEmpty());
    }

    @Test
    void preWithoutPostIsSettledByTheNextPromptBeforeItsYouEntry() {
        var b = new LiveBoard();
        b.accept(ev("PreToolUse", "Bash", "t1", null, null), 10);
        b.accept(ev("UserPromptSubmit", null, null, null, null), 30);
        assertTrue(b.running().isEmpty());
        var last = b.entries().get(b.entries().size() - 1);
        assertEquals(Stations.YOU, last.station());
        assertEquals(Status.OK, b.entries().get(0).status());
        assertEquals(30, b.entries().get(0).endedAt());
    }

    @Test
    void subagentCallSurvivesStopAndPromptUntilItsSubagentStops() {
        var b = new LiveBoard();
        b.accept(ev("SubagentStart", null, null, "a1", null), 1);
        b.accept(ev("PreToolUse", "Grep", "t1", "a1", null), 2);
        b.accept(ev("Stop", null, null, null, null), 3);
        assertEquals(1, b.running().size());
        b.accept(ev("UserPromptSubmit", null, null, null, null), 4);
        assertEquals(1, b.running().size());
        b.accept(ev("SubagentStop", null, null, "a1", null), 5);
        assertTrue(b.running().isEmpty());
    }

    @Test
    void aRepeatedPreToolUseOfARunningCallAddsNoEntryAndCountsOnce() {
        var b = new LiveBoard();
        b.accept(ev("PreToolUse", "Bash", "t1", null, null), 10);
        b.accept(ev("PreToolUse", "Bash", "t1", null, null), 11);
        assertEquals(1, b.entries().size());
        assertEquals(1, b.counts().get(Stations.SHELL));
    }
}
