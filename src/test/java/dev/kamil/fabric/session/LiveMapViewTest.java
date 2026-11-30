package dev.kamil.fabric.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.kamil.fabric.claude.live.LiveBoard;
import dev.kamil.fabric.claude.live.Stations;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;

class LiveMapViewTest {

    private static String line(String event, String tool, String id, String command) {
        return "{\"hook_event_name\":\"" + event + "\",\"tool_name\":\"" + tool + "\",\"tool_use_id\":\"" + id
                + "\",\"tool_input\":{\"command\":\"" + command + "\"}}";
    }

    private static LiveBoard board(long at, List<String> lines) {
        var b = new LiveBoard();
        b.acceptLines(lines, at);
        return b;
    }

    @Test
    void consecutiveOkCallsAtOneStationFoldIntoOneRowWithPlusN() {
        var lines = new ArrayList<String>();
        for (int i = 1; i <= 3; i++) {
            lines.add(line("PreToolUse", "Bash", "t" + i, "make " + i));
            lines.add(line("PostToolUse", "Bash", "t" + i, "make " + i));
        }
        var view = LiveMapView.of(board(0, lines), OptionalDouble.empty(), 10_000);
        assertEquals(1, view.rows().size());
        assertEquals(2, view.rows().get(0).more());
        assertEquals("·", view.rows().get(0).glyph());
        assertTrue(view.rows().get(0).text().endsWith("+2"));
    }

    @Test
    void aRunningOrFailedCallBreaksTheFold() {
        var b = board(0, List.of(line("PreToolUse", "Bash", "a", "make a"), line("PostToolUse", "Bash", "a", "make a"),
                line("PreToolUse", "Bash", "b", "make b"), line("PostToolUseFailure", "Bash", "b", "make b"),
                line("PreToolUse", "Bash", "c", "make c")));
        var rows = LiveMapView.of(b, OptionalDouble.empty(), 10_000).rows();
        assertEquals(3, rows.size());
        assertEquals("●", rows.get(0).glyph());
        assertEquals("✕", rows.get(1).glyph());
        assertEquals("·", rows.get(2).glyph());
    }

    @Test
    void badgeShowsFromTwoRunningCallsAndPulseExpiresAfter800Millis() {
        var b = board(1000, List.of(line("PreToolUse", "Bash", "a", "make a"), line("PreToolUse", "Bash", "b", "make b")));
        var shell = LiveMapView.of(b, OptionalDouble.empty(), 1400).stations().get(Stations.SHELL);
        assertEquals("×2", shell.badge());
        assertNotNull(shell.pulse());
        assertNull(LiveMapView.of(b, OptionalDouble.empty(), 1800).stations().get(Stations.SHELL).pulse());
    }

    @Test
    void contextBandsSwitchAt70And90() {
        assertEquals(LiveMapView.Band.NORMAL, LiveMapView.band(OptionalDouble.of(69.9)));
        assertEquals(LiveMapView.Band.AMBER, LiveMapView.band(OptionalDouble.of(70)));
        assertEquals(LiveMapView.Band.RED, LiveMapView.band(OptionalDouble.of(90)));
        assertEquals(LiveMapView.Band.NORMAL, LiveMapView.band(OptionalDouble.empty()));
    }

    @Test
    void aLongRunningCallIsActiveButDoesNotAnimate() {
        var b = board(1000, List.of(line("PreToolUse", "Bash", "a", "make a")));
        var view = LiveMapView.of(b, OptionalDouble.empty(), 6000);
        assertTrue(view.stations().get(Stations.SHELL).active());
        assertFalse(view.animating());
    }

    @Test
    void aFreshCallAnimatesWhileItsPulseRuns() {
        var b = board(1000, List.of(line("PreToolUse", "Bash", "a", "make a")));
        assertTrue(LiveMapView.of(b, OptionalDouble.empty(), 1100).animating());
    }
}
