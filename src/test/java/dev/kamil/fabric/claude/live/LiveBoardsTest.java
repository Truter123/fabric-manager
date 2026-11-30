package dev.kamil.fabric.claude.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.kamil.fabric.FxHarness;
import dev.kamil.fabric.session.LiveMapPanel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class LiveBoardsTest {

    private static final String LINE = "{\"hook_event_name\":\"PreToolUse\",\"tool_name\":\"Bash\","
            + "\"tool_use_id\":\"a\",\"tool_input\":{\"command\":\"make\"}}";

    @Test
    void feedLinesGoToTheirSessionsBoardOnly() {
        var boards = new LiveBoards();
        boards.accept("s1", FeedEvent.parse(LINE).stream().toList(), 1000L);
        assertEquals(1, boards.get("s1").orElseThrow().entries().size());
        assertTrue(boards.get("s2").isEmpty());
        boards.remove("s1");
        assertTrue(boards.get("s1").isEmpty());
    }

    @Test
    void thePanelShowsTheEntryOfTheTabWhoseSessionWasFed() throws Exception {
        Assumptions.assumeTrue(FxHarness.displayAvailable(), "no display");
        try {
            Platform.startup(() -> { });
        } catch (IllegalStateException alreadyStarted) {
            // another test class started it
        }
        Platform.setImplicitExit(false);
        var boards = new LiveBoards();
        var sessions = new HashMap<Tab, String>();
        var f = new CompletableFuture<Integer>();
        Platform.runLater(() -> {
            try {
                var tabs = new TabPane();
                var fed = new Tab("fed");
                var other = new Tab("other");
                tabs.getTabs().addAll(fed, other);
                sessions.put(fed, "s1");
                sessions.put(other, "s2");
                var panel = new LiveMapPanel(tabs, t -> boards.get(sessions.get(t)), t -> OptionalDouble.empty(),
                        () -> 1000L);
                boards.accept("s1", FeedEvent.parse(LINE).stream().toList(), 1000L);
                tabs.getSelectionModel().select(other);
                int otherRows = panel.view().rows().size();
                tabs.getSelectionModel().select(fed);
                panel.refresh();
                f.complete(panel.view().rows().size() * 10 + otherRows);
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        assertEquals(10, f.get(10, TimeUnit.SECONDS));
    }
}
