package dev.kamil.fabric.terminal;

import static dev.kamil.fabric.FxHarness.await;
import static dev.kamil.fabric.FxHarness.fx;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.kamil.fabric.FxHarness;
import dev.kamil.fabric.claude.usage.CodeBlocks.CodeBlock;
import java.util.ArrayList;
import java.util.List;
import javafx.scene.Scene;
import javafx.scene.control.ListView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The command list runs or copies a code block of Claude's last answer with the keyboard alone. */
class CommandPickerE2ETest {

    private static final CodeBlock RUN = new CodeBlock("bash", "ls -la");
    private static final CodeBlock JAVA = new CodeBlock("java", "int x = 1;");
    private static final CodeBlock MULTI = new CodeBlock("bash", "cd app\nmake\nmake test");

    private Stage owner;
    private CommandPicker picker;
    private final List<String> ran = new ArrayList<>();
    private final List<String> copied = new ArrayList<>();

    @BeforeAll
    static void startFx() {
        FxHarness.start();
    }

    @AfterEach
    void close() throws Exception {
        fx(() -> {
            if (picker != null) {
                picker.stage().hide();
            }
            if (owner != null) {
                owner.hide();
            }
            return null;
        });
    }

    private void open(CodeBlock... blocks) throws Exception {
        fx(() -> {
            owner = new Stage();
            owner.setScene(new Scene(new StackPane(), 200, 100));
            owner.show();
            picker = new CommandPicker(owner, List.of(blocks), ran::add, copied::add);
            picker.show();
            return null;
        });
        await(() -> picker.stage().isShowing());
    }

    private void key(KeyCode code, boolean ctrl) throws Exception {
        fx(() -> {
            var scene = picker.stage().getScene();
            var target = scene.getFocusOwner() != null ? scene.getFocusOwner() : scene.getRoot();
            target.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, ctrl, false, false));
            return null;
        });
    }

    private String clipboard() throws Exception {
        return fx(() -> Clipboard.getSystemClipboard().getString());
    }

    @Test
    void enterRunsARunnableBlockAndCloses() throws Exception {
        open(RUN, JAVA);

        key(KeyCode.ENTER, false);

        await(() -> !picker.stage().isShowing());
        assertEquals(List.of("ls -la"), ran);
        assertTrue(copied.isEmpty());
    }

    @Test
    void cCopiesTheSelectedBlock() throws Exception {
        open(RUN, JAVA);
        fx(() -> {
            ((ListView<?>) picker.stage().getScene().getRoot().lookup(".list-view")).getSelectionModel().select(1);
            return null;
        });

        key(KeyCode.C, false);

        await(() -> !picker.stage().isShowing());
        assertEquals("int x = 1;", clipboard());
        assertEquals(List.of("int x = 1;"), copied);
        assertTrue(ran.isEmpty());
    }

    @Test
    void ctrlCCopiesToo() throws Exception {
        open(RUN);

        key(KeyCode.C, true);

        await(() -> !picker.stage().isShowing());
        assertEquals("ls -la", clipboard());
        assertEquals(List.of("ls -la"), copied);
    }

    @Test
    void enterOnANonRunnableBlockCopiesInsteadOfRunning() throws Exception {
        open(JAVA);

        key(KeyCode.ENTER, false);

        await(() -> !picker.stage().isShowing());
        assertEquals("int x = 1;", clipboard());
        assertEquals(List.of("int x = 1;"), copied);
        assertTrue(ran.isEmpty());
    }

    @Test
    void escapeClosesWithoutAnyHandler() throws Exception {
        open(RUN);

        key(KeyCode.ESCAPE, false);

        await(() -> !picker.stage().isShowing());
        assertTrue(ran.isEmpty());
        assertTrue(copied.isEmpty());
    }

    @Test
    void aMultiLineRowShowsTheFirstLineAndTheLineCount() throws Exception {
        open(MULTI);

        var row = fx(() -> CommandPicker.rowText(MULTI));

        assertTrue(row.startsWith("cd app"), row);
        assertTrue(row.contains("(3 lines)"), row);
        assertFalse(row.contains("make"), row);
    }
}
