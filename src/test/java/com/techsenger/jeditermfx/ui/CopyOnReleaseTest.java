package com.techsenger.jeditermfx.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.techsenger.jeditermfx.core.TerminalDisplay;
import com.techsenger.jeditermfx.core.TerminalMode;
import com.techsenger.jeditermfx.core.model.JediTerminal;
import com.techsenger.jeditermfx.core.model.StyleState;
import com.techsenger.jeditermfx.core.model.TerminalTextBuffer;
import com.techsenger.jeditermfx.ui.settings.DefaultSettingsProvider;
import dev.kamil.fabric.FxHarness;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import javafx.event.Event;
import javafx.event.EventType;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Copy on select copies once, when the mouse button is released, never while the selection is still dragged. */
class CopyOnReleaseTest {

    @BeforeAll
    static void startFx() {
        FxHarness.start();
    }

    /** Records every copy instead of touching the system clipboard. */
    private static final class RecordingHandler implements TerminalCopyPasteHandler {
        final List<String> copies = new ArrayList<>();

        @Override
        public void setContents(String text, boolean useSystemSelectionClipboardIfAvailable) {
            copies.add(text);
        }

        @Override
        public String getContents(boolean useSystemSelectionClipboardIfAvailable) {
            return null;
        }
    }

    private static MouseEvent mouse(EventType<MouseEvent> type, double x, double y, int clickCount) {
        return new MouseEvent(type, x, y, x, y, MouseButton.PRIMARY, clickCount, false, false, false, false,
                type != MouseEvent.MOUSE_RELEASED, false, false, true, false, false, null);
    }

    @Test
    void copiesOnlyWhenTheButtonIsReleased() throws Exception {
        var handler = new RecordingHandler();
        var settings = new DefaultSettingsProvider() {
            @Override
            public boolean copyOnSelect() {
                return true;
            }
        };
        var buffer = new TerminalTextBuffer(20, 5, new StyleState());
        var display = (TerminalDisplay) Proxy.newProxyInstance(TerminalDisplay.class.getClassLoader(),
                new Class<?>[] {TerminalDisplay.class},
                (p, m, a) -> m.getReturnType() == boolean.class ? false : null);
        var terminal = new JediTerminal(display, buffer, new StyleState());
        terminal.setModeEnabled(TerminalMode.AutoWrap, true);
        terminal.writeString("hello world");

        var panel = FxHarness.fx(() -> {
            var p = new TerminalPanel(settings, buffer, new StyleState()) {
                @Override
                protected TerminalCopyPasteHandler createCopyPasteHandler() {
                    return handler;
                }
            };
            p.init();
            return p;
        });
        var canvas = panel.getCanvas();
        double w = panel.myCharSize.getWidth();
        double h = panel.myCharSize.getHeight();
        double y = h / 2;

        FxHarness.fx(() -> {
            Event.fireEvent(canvas, mouse(MouseEvent.MOUSE_PRESSED, w / 2, y, 1));
            for (int col = 1; col <= 8; col++) {
                Event.fireEvent(canvas, mouse(MouseEvent.MOUSE_DRAGGED, col * w + w / 2, y, 1));
            }
            return null;
        });
        assertTrue(handler.copies.isEmpty(), "nothing is copied while dragging: " + handler.copies);

        FxHarness.fx(() -> {
            Event.fireEvent(canvas, mouse(MouseEvent.MOUSE_RELEASED, 8 * w + w / 2, y, 1));
            return null;
        });
        assertEquals(1, handler.copies.size(), "one copy on release: " + handler.copies);
        assertEquals("hello wor", handler.copies.get(0));
    }
}
