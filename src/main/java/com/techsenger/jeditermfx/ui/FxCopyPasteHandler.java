package com.techsenger.jeditermfx.ui;

import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Copy and paste through the JavaFX system clipboard. The "selection" flag also keeps a private primary selection
 * (X11 style, for middle-click) and falls back to the system clipboard while nothing was selected yet.
 */
public final class FxCopyPasteHandler implements TerminalCopyPasteHandler {

    private static final Logger logger = LoggerFactory.getLogger(FxCopyPasteHandler.class);
    private static final long TIMEOUT_MS = 1000;

    private volatile String primary;

    @Override
    public void setContents(String text, boolean useSystemSelectionClipboardIfAvailable) {
        if (text == null) {
            return;
        }
        if (useSystemSelectionClipboardIfAvailable) {
            // Copy on select: the selection also goes to the clipboard, so Ctrl+Shift+V and other apps see it.
            primary = text;
        }
        if (Platform.isFxApplicationThread()) {
            put(text);
        } else {
            Platform.runLater(() -> put(text));
        }
    }

    @Override
    public String getContents(boolean useSystemSelectionClipboardIfAvailable) {
        if (useSystemSelectionClipboardIfAvailable && primary != null) {
            return primary;
        }
        if (Platform.isFxApplicationThread()) {
            return read();
        }
        var task = new FutureTask<>(this::read);
        Platform.runLater(task);
        try {
            return task.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            logger.info("clipboard read failed", e);
            return null;
        }
    }

    private static void put(String text) {
        try {
            var content = new ClipboardContent();
            content.putString(text);
            if (!Clipboard.getSystemClipboard().setContent(content)) {
                logger.warn("clipboard write was rejected");
            }
        } catch (RuntimeException e) {
            logger.warn("clipboard write failed", e);
        }
    }

    private String read() {
        try {
            var clipboard = Clipboard.getSystemClipboard();
            return clipboard.hasString() ? clipboard.getString() : null;
        } catch (RuntimeException e) {
            logger.info("clipboard read failed", e);
            return null;
        }
    }
}
