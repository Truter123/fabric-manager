package dev.kamil.fabric.claude.live;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.HashMap;

/**
 * One {@link LiveBoard} per session id, created on the first feed events and dropped when the tab closes. Like the
 * boards, it is used on the FX thread only.
 */
public final class LiveBoards {

    private final Map<String, LiveBoard> boards = new HashMap<>();

    /** Feeds parsed hook events to the session's board, creating it first (FX thread). */
    public void accept(String session, List<FeedEvent> events, long at) {
        var board = boards.computeIfAbsent(session, id -> new LiveBoard());
        for (var event : events) {
            board.accept(event, at);
        }
    }

    /** The session's board; empty for a session that never had feed lines. */
    public Optional<LiveBoard> get(String session) {
        return session == null ? Optional.empty() : Optional.ofNullable(boards.get(session));
    }

    public void remove(String session) {
        boards.remove(session);
    }
}
