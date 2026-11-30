package dev.kamil.fabric.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.techsenger.jeditermfx.ui.FxCopyPasteHandler;
import dev.kamil.fabric.FxHarness;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javafx.application.Platform;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The JavaFX clipboard needs a display, skipped without one. */
class FxCopyPasteHandlerTest {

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

    @Test
    void normalClipboardRoundtrips() throws Exception {
        var handler = new FxCopyPasteHandler();
        onFx(() -> {
            handler.setContents("hello clip", false);
            return handler.getContents(false);
        }, "hello clip");
    }

    @Test
    void selectionAlsoGoesToTheNormalClipboard() throws Exception {
        var handler = new FxCopyPasteHandler();
        onFx(() -> {
            handler.setContents("normal", false);
            handler.setContents("selected", true);
            return handler.getContents(true) + "/" + handler.getContents(false);
        }, "selected/selected");
    }

    @Test
    void selectionFallsBackToTheNormalClipboard() throws Exception {
        var handler = new FxCopyPasteHandler();
        onFx(() -> {
            handler.setContents("only normal", false);
            return handler.getContents(true);
        }, "only normal");
    }

    @Test
    void readsFromAnotherThread() throws Exception {
        var handler = new FxCopyPasteHandler();
        onFx(() -> {
            handler.setContents("from fx", false);
            return handler.getContents(false);
        }, "from fx");
        assertEquals("from fx", handler.getContents(false));
    }

    private static void onFx(Supplier<String> body, String expected) throws Exception {
        var result = new CompletableFuture<String>();
        Platform.runLater(() -> {
            try {
                result.complete(body.get());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        assertEquals(expected, result.get(5, TimeUnit.SECONDS));
    }
}
