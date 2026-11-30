package dev.kamil.fabric.terminal;

import com.techsenger.jeditermfx.core.TerminalDisplay;
import com.techsenger.jeditermfx.core.model.JediTerminal;
import com.techsenger.jeditermfx.core.model.StyleState;
import com.techsenger.jeditermfx.core.model.TerminalTextBuffer;
import org.jetbrains.annotations.NotNull;

/**
 * JediTerminal with its cursor row kept at 1 or more. Rows are 1-based, but jeditermfx 1.1.0 clamps
 * CUP/VPA row 0 (and backspace past the top-left cell) to row 0, so every erase after it targets line -1
 * and logs "Attempt to erase characters in line: -1". VT100 treats row 0 as row 1; so do we.
 */
final class SafeTerminal extends JediTerminal {

    SafeTerminal(@NotNull TerminalDisplay display, @NotNull TerminalTextBuffer buf, @NotNull StyleState initialStyle) {
        super(display, buf, initialStyle);
    }

    @Override
    public void cursorPosition(int x, int y) {
        super.cursorPosition(x, Math.max(1, y));
    }

    @Override
    public void linePositionAbsolute(int y) {
        super.linePositionAbsolute(Math.max(1, y));
    }

    @Override
    public void eraseInLine(int arg) {
        keepRowOnScreen();
        super.eraseInLine(arg);
    }

    @Override
    public void eraseInDisplay(int arg) {
        keepRowOnScreen();
        super.eraseInDisplay(arg);
    }

    @Override
    public void eraseCharacters(int count) {
        keepRowOnScreen();
        super.eraseCharacters(count);
    }

    private void keepRowOnScreen() {
        if (getY() < 1) {
            setY(1);
        }
    }
}
