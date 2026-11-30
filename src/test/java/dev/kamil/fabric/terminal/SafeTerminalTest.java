package dev.kamil.fabric.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.techsenger.jeditermfx.core.TerminalDisplay;
import com.techsenger.jeditermfx.core.model.StyleState;
import com.techsenger.jeditermfx.core.model.TerminalTextBuffer;
import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;

class SafeTerminalTest {

    private final SafeTerminal terminal = newTerminal();

    private static SafeTerminal newTerminal() {
        var display = (TerminalDisplay) Proxy.newProxyInstance(TerminalDisplay.class.getClassLoader(),
                new Class<?>[] {TerminalDisplay.class},
                (p, m, a) -> m.getReturnType() == boolean.class ? false : null);
        var style = new StyleState();
        return new SafeTerminal(display, new TerminalTextBuffer(80, 24, style), style);
    }

    @Test
    void cursorPositionRowZeroLandsOnRowOne() {
        terminal.cursorPosition(5, 0); // CSI 0;5H

        assertEquals(1, terminal.getY());
    }

    @Test
    void linePositionAbsoluteRowZeroLandsOnRowOne() {
        terminal.linePositionAbsolute(0); // CSI 0d

        assertEquals(1, terminal.getY());
    }

    @Test
    void eraseAfterCursorWentAboveTopErasesRowOne() {
        terminal.writeString("abc");
        terminal.cursorPosition(1, 1);
        terminal.backspace(); // from the top-left cell, jeditermfx moves the row to 0

        terminal.eraseInLine(2);

        assertEquals(1, terminal.getY());
    }
}
