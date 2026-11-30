package com.techsenger.jeditermfx.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.techsenger.jeditermfx.core.TerminalDisplay;
import com.techsenger.jeditermfx.core.TerminalMode;
import com.techsenger.jeditermfx.core.compatibility.Point;
import com.techsenger.jeditermfx.core.model.JediTerminal;
import com.techsenger.jeditermfx.core.model.SelectionUtil;
import com.techsenger.jeditermfx.core.model.StyleState;
import com.techsenger.jeditermfx.core.model.TerminalTextBuffer;
import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;

/** A command the terminal wrapped over two rows copies as one line; two real lines keep their newline. */
class SoftWrapCopyTest {

    private static final int COLUMNS = 20;

    private final TerminalTextBuffer buffer = new TerminalTextBuffer(COLUMNS, 5, new StyleState());
    private final JediTerminal terminal = newTerminal(buffer);

    private static JediTerminal newTerminal(TerminalTextBuffer buffer) {
        var display = (TerminalDisplay) Proxy.newProxyInstance(TerminalDisplay.class.getClassLoader(),
                new Class<?>[] {TerminalDisplay.class},
                (p, m, a) -> m.getReturnType() == boolean.class ? false : null);
        var terminal = new JediTerminal(display, buffer, new StyleState());
        terminal.setModeEnabled(TerminalMode.AutoWrap, true);
        return terminal;
    }

    /** What a drag from the first cell of row 0 to the given cell (the last typed character) copies. */
    private String dragCopy(int lastColumn, int lastRow) {
        return TerminalPanel.cleanCopy(
                SelectionUtil.getSelectedText(new Point(0, 0), new Point(lastColumn, lastRow), buffer));
    }

    @Test
    void commandWrappedOverTwoRowsCopiesAsOneLine() {
        var command = "git commit -m 'a long message'";
        terminal.writeUnwrappedString(command);

        assertEquals(command, dragCopy(command.length() - COLUMNS, 1));
    }

    @Test
    void twoRealLinesCopyWithANewline() {
        terminal.writeString("echo one");
        terminal.carriageReturn();
        terminal.newLine();
        terminal.writeString("echo two");

        assertEquals("echo one\necho two", dragCopy(8, 1));
    }
}
