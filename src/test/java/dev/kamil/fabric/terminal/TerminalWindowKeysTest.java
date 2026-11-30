package dev.kamil.fabric.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import dev.kamil.fabric.FxHarness;
import dev.kamil.fabric.Shortcut;
import dev.kamil.fabric.session.Account;
import dev.kamil.fabric.session.Tool;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.event.Event;
import javafx.scene.Scene;
import javafx.scene.control.TabPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Which keys pressed in a focused terminal reach the window's accelerators: a real tab, a real scene, the key fired
 * at the terminal canvas so the tab's filter, the terminal's key handling and the accelerators all run in order.
 */
class TerminalWindowKeysTest {

    /** An argument no login profile runs, so a process carrying it is the test's own. */
    private static final String MARKER = "4242";
    private static final String LONG_RUNNING = "sleep " + MARKER;

    private TerminalTab tab;
    private Stage stage;
    private Scene scene;
    private Path home;

    @BeforeAll
    static void startFx() {
        FxHarness.start();
    }

    @BeforeEach
    void showTab(@TempDir Path home) throws Exception {
        this.home = home;
        var dir = Files.createDirectories(home.resolve("project"));
        FxHarness.fx(() -> {
            tab = TerminalTab.open(Tool.SHELL, dir, Account.personal(home));
            stage = new Stage();
            scene = new Scene(new TabPane(tab), 600, 400);
            stage.setScene(scene);
            stage.show();
            return null;
        });
        FxHarness.fx(() -> {
            tab.focus();
            return null;
        });
        FxHarness.await(() -> {
            tab.focus();
            return scene.getFocusOwner() instanceof javafx.scene.canvas.Canvas;
        });
    }

    @AfterEach
    void close() throws Exception {
        // A shell still busy with its profile asks before it closes; answer it instead of blocking the FX thread.
        javafx.application.Platform.runLater(tab::requestClose);
        FxHarness.await(() -> {
            if (FxHarness.dialog() != null) {
                FxHarness.dialog().getButtonTypes().stream().filter(t -> t.getText().equals("Close tab"))
                        .findFirst().ifPresent(t -> ((javafx.scene.control.Button) FxHarness.dialog()
                                .lookupButton(t)).fire());
            }
            return tab.getTabPane() == null;
        });
        FxHarness.fx(() -> {
            stage.hide();
            return null;
        });
        marked().forEach(ProcessHandle::destroyForcibly);
    }

    /** The processes this test started with {@link #LONG_RUNNING}, found by their command line. */
    private static java.util.List<ProcessHandle> marked() {
        return ProcessHandle.current().descendants().filter(p -> p.info().arguments()
                .map(a -> java.util.Arrays.asList(a).contains(MARKER)).orElse(false)).toList();
    }

    /** Presses ctrl+shift+code on the focused terminal; returns how often the combination's accelerator ran. */
    private int press(KeyCombination accelerator, KeyCode code, String text) throws Exception {
        var ran = new AtomicInteger();
        FxHarness.fx(() -> {
            scene.getAccelerators().put(accelerator, ran::incrementAndGet);
            Event.fireEvent(scene.getFocusOwner(), new KeyEvent(KeyEvent.KEY_PRESSED, "", text, code, true, true,
                    false, false));
            return null;
        });
        Thread.sleep(100);
        return ran.get();
    }

    @Test
    void changesKeyIsNotTheTerminalCopyKey() {
        assertNotEquals(KeyCode.C, ((javafx.scene.input.KeyCodeCombination) Shortcut.CHANGES.combo()).getCode());
    }

    @Test
    void ctrlShiftCIsTerminalCopyAndDoesNotOpenChanges() throws Exception {
        var copy = new javafx.scene.input.KeyCodeCombination(KeyCode.C, KeyCombination.CONTROL_DOWN,
                KeyCombination.SHIFT_DOWN);
        assertEquals(0, press(copy, KeyCode.C, ""), "Ctrl+Shift+C must stay with the terminal");
        assertEquals(0, press(copy, KeyCode.C, "\u0003"), "Ctrl+Shift+C (control char text) stays with the terminal");
    }

    @Test
    void ctrlShiftVIsTerminalPasteAndStaysWithTheTerminal() throws Exception {
        var paste = new javafx.scene.input.KeyCodeCombination(KeyCode.V, KeyCombination.CONTROL_DOWN,
                KeyCombination.SHIFT_DOWN);
        assertEquals(0, press(paste, KeyCode.V, ""), "Ctrl+Shift+V must stay with the terminal");
        assertEquals(0, press(paste, KeyCode.V, "\u0016"), "Ctrl+Shift+V (control char text) stays with the terminal");
    }

    @Test
    void changesKeyWithControlCharacterTextReachesTheWindowFromATerminal() throws Exception {
        var changesCode = ((javafx.scene.input.KeyCodeCombination) Shortcut.CHANGES.combo()).getCode();
        assertEquals(1, press(Shortcut.CHANGES.combo(), changesCode, ""));
        assertEquals(1, press(Shortcut.CHANGES.combo(), changesCode, "\u0013"));
    }

    /** Registers the same body the app runs for Ctrl+Shift+W and fires the key at the focused canvas. */
    private void pressClose() throws Exception {
        FxHarness.fx(() -> {
            scene.getAccelerators().put(Shortcut.CLOSE.combo(), () -> javafx.application.Platform.runLater(() -> {
                if (!tab.closeSplitIfFocused()) {
                    tab.requestClose();
                }
            }));
            Event.fireEvent(scene.getFocusOwner(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "\u0017", KeyCode.W, true,
                    true, false, false));
            return null;
        });
    }

    private void openSplit(String command) throws Exception {
        var mainCanvas = FxHarness.fx(() -> scene.getFocusOwner());
        FxHarness.fx(() -> {
            tab.runInShell(command);
            return null;
        });
        FxHarness.await(() -> tab.hasSplit() && scene.getFocusOwner() instanceof javafx.scene.canvas.Canvas
                && scene.getFocusOwner() != mainCanvas);
    }

    /**
     * Opens the split and waits until its login shell has read its profile and sits idle. The shell runs short-lived
     * children while it reads the profile, so "no child" alone is not enough: the shell has to have run a command
     * the test typed (a builtin that leaves a file, no child of its own), and then stay free of children.
     */
    private void openIdleSplit() throws Exception {
        var ready = home.resolve("ready");
        openSplit("echo ready > '" + ready + "'");
        FxHarness.await(() -> Files.exists(ready));
        var idle = new AtomicInteger();
        FxHarness.await(() -> idle.updateAndGet(n -> tab.splitBusy() ? 0 : n + 1) >= 6);
    }

    @Test
    void ctrlShiftWInTheSplitShellClosesOnlyTheSplit() throws Exception {
        openIdleSplit();
        var splitCanvas = FxHarness.fx(() -> scene.getFocusOwner());
        pressClose();
        FxHarness.await(() -> !tab.hasSplit() && scene.getFocusOwner() instanceof javafx.scene.canvas.Canvas
                && scene.getFocusOwner() != splitCanvas);
        assertEquals(scene.getRoot(), FxHarness.fx(() -> tab.getTabPane()));
    }

    @Test
    void ctrlShiftWInTheMainPaneClosesTheTabWithOrWithoutASplit() throws Exception {
        var mainCanvas = FxHarness.fx(() -> scene.getFocusOwner());
        openIdleSplit();
        FxHarness.fx(() -> {
            tab.focus();
            return null;
        });
        FxHarness.await(() -> scene.getFocusOwner() == mainCanvas);
        pressClose();
        FxHarness.await(() -> {
            if (FxHarness.dialog() != null) {
                FxHarness.dialog().getButtonTypes().stream().filter(t -> t.getText().equals("Close tab"))
                        .findFirst().ifPresent(t -> ((javafx.scene.control.Button) FxHarness.dialog()
                                .lookupButton(t)).fire());
            }
            return tab.getTabPane() == null;
        });
    }

    @Test
    void aBusySplitShellAsksBeforeItCloses() throws Exception {
        openIdleSplit();
        FxHarness.fx(() -> {
            tab.runInShell(LONG_RUNNING);
            return null;
        });
        // The test's own child, not a profile child: it stays alive until the cleanup kills it.
        FxHarness.await(() -> !marked().isEmpty() && tab.splitBusy());
        pressClose();
        FxHarness.await(() -> FxHarness.dialog() != null);
        assertEquals("Close the split shell?", FxHarness.fx(() -> FxHarness.dialog().getHeaderText()));
        FxHarness.press("Cancel");
        FxHarness.await(() -> FxHarness.dialog() == null);
        assertEquals(true, FxHarness.fx(() -> tab.hasSplit()));
        pressClose();
        FxHarness.await(() -> FxHarness.dialog() != null);
        FxHarness.press("Close shell");
        FxHarness.await(() -> !tab.hasSplit());
        assertEquals(true, FxHarness.fx(() -> tab.getTabPane() != null));
    }

    @Test
    void ctrlShiftXReachesTheWindowFromATerminal() throws Exception {
        var commands = Shortcut.COMMANDS.combo();
        assertEquals(1, press(commands, KeyCode.X, ""));
    }

    @Test
    void ctrlShiftXWithControlCharacterTextReachesTheWindowFromATerminal() throws Exception {
        var commands = Shortcut.COMMANDS.combo();
        assertEquals(1, press(commands, KeyCode.X, "\u0018"));
    }

    @Test
    void keysTheTerminalOwnsAreNeverTakenByAWindowAccelerator() throws Exception {
        var split = new javafx.scene.input.KeyCodeCombination(KeyCode.D, KeyCombination.CONTROL_DOWN,
                KeyCombination.SHIFT_DOWN);
        assertEquals(0, press(split, KeyCode.D, "\u0004"), "Ctrl+Shift+D (split) stays with the terminal");
    }
}
