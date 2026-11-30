package dev.kamil.fabric.claude.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FeedEventTest {

    @Test
    void parsesPreToolUse() {
        var line = "{\"session_id\":\"s1\",\"transcript_path\":\"/t/s1.jsonl\",\"cwd\":\"/work\","
                + "\"hook_event_name\":\"PreToolUse\",\"tool_name\":\"Bash\","
                + "\"tool_input\":{\"command\":\"ls -la\",\"description\":\"List files\"},\"tool_use_id\":\"toolu_01\"}";
        var event = FeedEvent.parse(line).orElseThrow();
        assertEquals("PreToolUse", event.event());
        assertEquals("Bash", event.tool());
        assertEquals("ls -la", event.input().get("command").asText());
        assertEquals("toolu_01", event.toolUseId());
        assertEquals("s1", event.sessionId());
        assertNull(event.agentId());
        assertNull(event.error());
    }

    @Test
    void parsesPostToolUseFailureWithErrorAndAgent() {
        var line = "{\"session_id\":\"s1\",\"hook_event_name\":\"PostToolUseFailure\",\"tool_name\":\"Bash\","
                + "\"tool_input\":{\"command\":\"false\"},\"tool_use_id\":\"toolu_02\",\"agent_id\":\"a7\","
                + "\"error\":\"Command exited with non-zero status code 1\"}";
        var event = FeedEvent.parse(line).orElseThrow();
        assertEquals("PostToolUseFailure", event.event());
        assertEquals("Command exited with non-zero status code 1", event.error());
        assertEquals("a7", event.agentId());
    }

    @Test
    void skipsBrokenLines() {
        assertTrue(FeedEvent.parse("{\"hook_event_name\":\"Pre").isEmpty());
        assertTrue(FeedEvent.parse("not json").isEmpty());
        assertTrue(FeedEvent.parse("[1,2]").isEmpty());
        assertTrue(FeedEvent.parse("").isEmpty());
        assertTrue(FeedEvent.parse(null).isEmpty());
    }
}
