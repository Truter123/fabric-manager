package dev.kamil.fabric;

import dev.kamil.fabric.toast.Toasts;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Copies text to the system clipboard and, when there are toasts, confirms it with a "Copied" toast. */
public final class Clip {

    private static final Logger logger = LoggerFactory.getLogger(Clip.class);
    private static final int TOAST_LENGTH = 60;

    private Clip() {
    }

    /**
     * Writes {@code text} to the system clipboard and shows "Copied" with its first line, cut to 60 characters.
     * {@code toasts} may be null: then only the clipboard is written. A null or blank text does nothing. Call on the
     * FX thread; a clipboard failure is logged, never thrown, and shown as an error toast instead of "Copied".
     * Returns true when the clipboard was written (false for a blank text or a failure).
     */
    public static boolean copy(String text, Toasts toasts) {
        if (text == null || text.isBlank()) {
            return false;
        }
        if (!write(text)) {
            if (toasts != null) {
                toasts.show("Copy failed", "Could not write to the clipboard");
            }
            return false;
        }
        show(text, toasts);
        return true;
    }

    /** Only the toast, for a caller that wrote the clipboard itself. */
    public static void show(String text, Toasts toasts) {
        if (toasts == null || text == null || text.isBlank()) {
            return;
        }
        toasts.show("Copied", preview(text));
    }

    /** The real clipboard write; tests swap it to simulate a failure. */
    static Consumer<String> writer = text -> {
        var content = new ClipboardContent();
        content.putString(text);
        if (!Clipboard.getSystemClipboard().setContent(content)) {
            throw new IllegalStateException("clipboard refused the content");
        }
    };

    /** Only the clipboard write. Returns true on success; a failure is logged at warn. */
    public static boolean write(String text) {
        try {
            writer.accept(text);
            return true;
        } catch (RuntimeException e) {
            logger.warn("clipboard write failed", e);
            return false;
        }
    }

    /**
     * Ctrl+C on {@code control} copies {@code value} (nothing when it is null) and, as feedback, shows "Copied ..." in
     * {@code hint} for two seconds. Only the control itself is hooked, so a text field next to it keeps its own copy.
     */
    public static void onCtrlC(Node control, Supplier<String> value, Label hint) {
        var original = hint.getText();
        var pause = new PauseTransition(Duration.seconds(2));
        pause.setOnFinished(e -> hint.setText(original));
        control.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() != KeyCode.C || !e.isControlDown() || e.isShiftDown() || e.isAltDown()) {
                return;
            }
            var text = value.get();
            if (text == null || text.isBlank()) {
                return;
            }
            e.consume();
            hint.setText(copy(text, null) ? "Copied " + preview(text) : "Copy failed");
            pause.playFromStart();
        });
    }

    static String preview(String text) {
        var line = text.strip().lines().findFirst().orElse("");
        return line.length() > TOAST_LENGTH ? line.substring(0, TOAST_LENGTH) : line;
    }
}
