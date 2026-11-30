package dev.kamil.fabric;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import javafx.application.Platform;
import javafx.scene.input.Clipboard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class DialogsCopyE2ETest {

    @BeforeAll
    static void start() {
        Assumptions.assumeTrue(FxHarness.displayAvailable(), "no display");
        FxHarness.start();
    }

    @AfterEach
    void close() throws Exception {
        FxHarness.closeDialogs();
    }

    @Test
    void copyButtonPutsHeaderAndMessageOnTheClipboardAndKeepsTheDialogOpen() throws Exception {
        Platform.runLater(() -> Dialogs.error(null, "Failed", "disk is full"));
        FxHarness.await(() -> FxHarness.dialog() != null);
        FxHarness.press("Copy");
        assertEquals("Failed\ndisk is full", FxHarness.fx(() -> Clipboard.getSystemClipboard().getString()));
        assertNotNull(FxHarness.fx(FxHarness::dialog), "dialog stays open");
        FxHarness.press("OK");
        FxHarness.await(() -> FxHarness.dialog() == null);
    }

    @Test
    void anExceptionWithoutAMessageShowsItsClassName() {
        assertEquals("java.lang.IllegalStateException", Dialogs.messageOf(new IllegalStateException()));
        assertEquals("boom", Dialogs.messageOf(new IllegalStateException("boom")));
    }
}
