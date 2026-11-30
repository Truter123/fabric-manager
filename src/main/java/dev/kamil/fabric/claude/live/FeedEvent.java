package dev.kamil.fabric.claude.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;

/** One hook event from a session's .feed file: the stdin JSON Claude Code gave the hook. */
public record FeedEvent(String event, String tool, JsonNode input, String toolUseId, String agentId, String error,
        String sessionId) {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Parses one feed line; empty for a blank, broken or non-object line. */
    public static Optional<FeedEvent> parse(String line) {
        if (line == null || line.isBlank()) {
            return Optional.empty();
        }
        try {
            var root = JSON.readTree(line);
            if (root == null || !root.isObject()) {
                return Optional.empty();
            }
            return Optional.of(new FeedEvent(text(root, "hook_event_name"), text(root, "tool_name"),
                    root.get("tool_input"), text(root, "tool_use_id"), text(root, "agent_id"),
                    text(root, "error"), text(root, "session_id")));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static String text(JsonNode root, String field) {
        var node = root.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }
}
