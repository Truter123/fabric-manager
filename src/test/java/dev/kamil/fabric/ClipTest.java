package dev.kamil.fabric;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ClipTest {

    @BeforeAll
    static void start() {
        Assumptions.assumeTrue(FxHarness.displayAvailable(), "no display");
        FxHarness.start();
    }

    private static String clipboard() throws Exception {
        return FxHarness.fx(() -> Clipboard.getSystemClipboard().getString());
    }

    @Test
    void copyPutsTheTextOnTheClipboardWithoutToasts() throws Exception {
        FxHarness.fx(() -> {
            Clip.copy("hello clip", null);
            return null;
        });
        assertEquals("hello clip", clipboard());
    }

    @Test
    void blankOrNullTextDoesNothing() throws Exception {
        FxHarness.fx(() -> {
            var content = new ClipboardContent();
            content.putString("keep");
            Clipboard.getSystemClipboard().setContent(content);
            Clip.copy("  \n", null);
            Clip.copy(null, null);
            return null;
        });
        assertEquals("keep", clipboard());
    }

    @Test
    void failedWriteShowsNoCopiedToastAndReturnsFalse() throws Exception {
        var toasts = FxHarness.fx(() -> new dev.kamil.fabric.toast.Toasts());
        var real = Clip.writer;
        try {
            Clip.writer = t -> {
                throw new IllegalStateException("boom");
            };
            var ok = FxHarness.fx(() -> Clip.copy("hello", toasts));
            assertEquals(false, ok);
            var texts = FxHarness.fx(() -> toasts.lookupAll(".label").stream()
                    .map(n -> ((javafx.scene.control.Label) n).getText()).toList());
            assertTrue(texts.contains("Copy failed"), texts.toString());
            assertTrue(!texts.contains("Copied"), texts.toString());
        } finally {
            Clip.writer = real;
        }
    }

    @Test
    void previewIsTheFirstLineCutTo60Characters() {
        assertEquals("one", Clip.preview("one\ntwo"));
        assertEquals(60, Clip.preview("x".repeat(100)).length());
        assertTrue(Clip.preview("").isEmpty());
    }
}
