package dev.kamil.fabric.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.kamil.fabric.FxHarness;
import dev.kamil.fabric.session.Account;
import dev.kamil.fabric.session.Tool;
import java.nio.file.Path;
import javafx.scene.Scene;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A shell opens in its own owned window, not as a tab of the main window. */
class TerminalWindowE2ETest {

    @TempDir
    Path dir;

    @BeforeAll
    static void startFx() {
        FxHarness.start();
    }

    private record Setup(Stage main, TabPane mainTabs, TerminalWindow window) { }

    private Setup open() throws Exception {
        return FxHarness.fx(() -> {
            var main = new Stage();
            var mainTabs = new TabPane();
            main.setScene(new Scene(mainTabs, 400, 300));
            main.show();
            var tab = TerminalTab.open(Tool.SHELL, dir, Account.personal(Path.of(System.getProperty("user.home"))), TerminalTab.Lifecycle.NONE);
            var window = new TerminalWindow(main, tab);
            window.show();
            return new Setup(main, mainTabs, window);
        });
    }

    @Test
    void shellOpensInAnOwnedWindowWithoutAMainTab() throws Exception {
        var s = open();
        try {
            FxHarness.fx(() -> {
                assertSame(s.main(), s.window().stage().getOwner());
                assertTrue(s.window().stage().isShowing());
                assertEquals(1, s.window().tab().getTabPane().getTabs().size());
                assertEquals(dir, s.window().tab().directory());
                assertTrue(s.window().stage().getTitle().endsWith(dir.getFileName().toString()));
                assertTrue(s.mainTabs().getTabs().isEmpty());
                var pane = s.window().tab().getTabPane();
                pane.applyCss();
                pane.layout();
                var header = pane.lookup(".tab-header-area");
                assertTrue(header != null && header.getLayoutBounds().getHeight() == 0,
                        "the one-tab shell window shows no tab header");
                return null;
            });
        } finally {
            FxHarness.fx(() -> {
                s.window().close();
                s.main().hide();
                return null;
            });
        }
    }

    @Test
    void hidingTheWindowReleasesTheShell() throws Exception {
        var s = open();
        try {
            FxHarness.await(() -> s.window().tab().alive());
            FxHarness.fx(() -> {
                s.window().stage().hide();
                return null;
            });
            FxHarness.await(() -> !s.window().tab().alive());
        } finally {
            FxHarness.fx(() -> {
                s.window().close();
                s.main().hide();
                return null;
            });
        }
    }

    @Test
    void theTabEmptyingHidesTheWindow() throws Exception {
        var s = open();
        try {
            FxHarness.fx(() -> {
                s.window().tab().getTabPane().getTabs().clear();
                return null;
            });
            assertFalse(FxHarness.fx(() -> s.window().stage().isShowing()));
        } finally {
            FxHarness.fx(() -> {
                s.window().close();
                s.main().hide();
                return null;
            });
        }
    }
}
