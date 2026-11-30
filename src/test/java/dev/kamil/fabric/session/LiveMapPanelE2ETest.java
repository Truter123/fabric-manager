package dev.kamil.fabric.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.kamil.fabric.FxHarness;
import dev.kamil.fabric.claude.live.LiveBoard;
import dev.kamil.fabric.claude.live.Stations;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Drives the real live map panel over plain tabs with fake boards fed real hook JSON lines; skipped without a display. */
class LiveMapPanelE2ETest {

    private final Map<Tab, LiveBoard> boards = new HashMap<>();
    private Stage stage;
    private TabPane tabs;
    private LiveMapPanel panel;
    private Tab one;
    private Tab two;
    private Tab shell;

    @BeforeAll
    static void startFx() {
        Assumptions.assumeTrue(FxHarness.displayAvailable(), "no display");
        try {
            Platform.startup(() -> { });
        } catch (IllegalStateException alreadyStarted) {
            // another test class started it
        }
        Platform.setImplicitExit(false);
    }

    @BeforeEach
    void open() throws Exception {
        fx(() -> {
            tabs = new TabPane();
            one = new Tab("one");
            two = new Tab("two");
            shell = new Tab("shell");
            tabs.getTabs().addAll(one, two, shell);
            boards.put(one, new LiveBoard());
            boards.put(two, new LiveBoard());
            panel = new LiveMapPanel(tabs, t -> Optional.ofNullable(boards.get(t)), t -> OptionalDouble.of(50),
                    () -> 1000L);
            stage = new Stage();
            stage.setScene(new javafx.scene.Scene(new javafx.scene.layout.BorderPane(tabs, null, panel, null, null),
                    900, 600));
            stage.show();
            return null;
        });
    }

    @AfterEach
    void close() throws Exception {
        fx(() -> {
            stage.close();
            return null;
        });
    }

    private static String line(String event, String tool, String id, String command) {
        return "{\"hook_event_name\":\"" + event + "\",\"tool_name\":\"" + tool + "\",\"tool_use_id\":\"" + id
                + "\",\"tool_input\":{\"command\":\"" + command + "\"}}";
    }

    private void select(Tab tab) throws Exception {
        fx(() -> {
            tabs.getSelectionModel().select(tab);
            return null;
        });
    }

    private void feed(Tab tab, String... lines) throws Exception {
        fx(() -> {
            boards.get(tab).acceptLines(List.of(lines), 1000L);
            panel.refresh();
            return null;
        });
    }

    private List<String> rowTexts() throws Exception {
        return fx(() -> panel.lookupAll(".live-row").stream().map(n -> ((Label) n).getText()).toList());
    }

    @Test
    void threeRunningBashCallsShowTimesThreeAndThreeRunningRows() throws Exception {
        select(one);
        feed(one, line("PreToolUse", "Bash", "a", "make a"), line("PreToolUse", "Bash", "b", "make b"),
                line("PreToolUse", "Bash", "c", "make c"));
        assertEquals("×3", fx(() -> panel.view().stations().get(Stations.SHELL).badge()));
        var rows = rowTexts();
        assertEquals(3, rows.size());
        assertTrue(rows.stream().allMatch(r -> r.startsWith("●")));
    }

    @Test
    void aFailureShowsACrossRowAndAFaultDot() throws Exception {
        select(one);
        feed(one, line("PreToolUse", "Bash", "a", "make a"), line("PostToolUseFailure", "Bash", "a", "make a"));
        assertTrue(rowTexts().get(0).startsWith("✕"));
        assertEquals(1, fx(() -> panel.view().stations().get(Stations.SHELL).faults()));
    }

    @Test
    void switchingTabsShowsTheOtherTabsBoard() throws Exception {
        feed(one, line("PreToolUse", "Bash", "a", "make a"));
        feed(two, line("PreToolUse", "Bash", "x", "make b"), line("PostToolUse", "Bash", "x", "make b"),
                line("PreToolUse", "Read", "y", "make b"));
        select(one);
        assertEquals(1, rowTexts().size());
        select(two);
        assertEquals(2, rowTexts().size());
    }

    @Test
    void aFullFeedKeepsThePanelAtItsWidthAndInsideTheWindow() throws Exception {
        select(one);
        var lines = new String[20];
        for (int i = 0; i < lines.length; i++) {
            // Alternating tools: no two neighbours fold into one row, so the feed is as long as it gets.
            lines[i] = line("PreToolUse", i % 2 == 0 ? "Bash" : "Read", "id" + i,
                    "a long command that is wider than the panel " + "x".repeat(80) + i);
        }
        feed(one, lines);
        for (int pass = 0; pass < 6; pass++) {
            fx(() -> {
                var root = panel.getScene().getRoot();
                root.requestLayout();
                root.applyCss();
                root.layout();
                return null;
            });
        }
        assertEquals(LiveMapView.MAX_ROWS, rowTexts().size());
        assertEquals(LiveMapPanel.PANEL_WIDTH, fx(panel::getWidth), "the panel must not grow with its content");
        double sceneHeight = fx(() -> panel.getScene().getHeight());
        assertTrue(fx(() -> panel.localToScene(panel.getBoundsInLocal()).getMaxY()) <= sceneHeight,
                "the panel must end inside the window");
        var feedBox = fx(() -> panel.lookup(".live-feed"));
        assertTrue(fx(() -> feedBox.localToScene(feedBox.getBoundsInLocal()).getMaxY()) <= sceneHeight,
                "rows that do not fit are cut, not drawn below the window");
        var canvas = fx(() -> (javafx.scene.canvas.Canvas) panel.lookup("Canvas"));
        assertTrue(fx(canvas::getWidth) > 200 && fx(canvas::getWidth) < LiveMapPanel.PANEL_WIDTH,
                "the map is sized by the first layout");
        assertTrue(fx(canvas::getHeight) >= LiveMapPanel.MAP_MIN_HEIGHT);
    }

    @Test
    void aShellTabWithoutABoardShowsTheEmptyState() throws Exception {
        select(shell);
        assertTrue(fx(() -> panel.view().empty()));
        assertEquals(0, rowTexts().size());
        assertTrue(fx(() -> ((Label) panel.lookup(".live-empty")).isVisible()));
        assertEquals("No Claude activity in this tab", fx(() -> ((Label) panel.lookup(".live-empty")).getText()));
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        var future = new CompletableFuture<T>();
        Platform.runLater(() -> {
            try {
                future.complete(action.call());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return future.get(10, TimeUnit.SECONDS);
    }
}
