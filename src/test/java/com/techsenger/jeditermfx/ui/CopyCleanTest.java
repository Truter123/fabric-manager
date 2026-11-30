package com.techsenger.jeditermfx.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class CopyCleanTest {

    @Test
    void trailingPaddingGoes() {
        assertEquals("ls -la\necho hi", TerminalPanel.cleanCopy("ls -la      \necho hi   "));
    }

    @Test
    void sharedIndentGoesAndRelativeIndentStays() {
        assertEquals("if x; then\n  echo y\n\nfi", TerminalPanel.cleanCopy("    if x; then\n      echo y\n   \n    fi"));
    }

    @Test
    void textWithoutIndentIsUnchanged() {
        assertEquals("a b", TerminalPanel.cleanCopy("a b"));
    }

    @Test
    void claudeParagraphWrappedAtColumnsJoins() {
        var text = "  The quick brown fox jumps over the\n  lazy dog and keeps running farther\n  away";
        assertEquals("The quick brown fox jumps over the lazy dog and keeps running farther away",
                TerminalPanel.cleanCopy(text, 40));
    }

    @Test
    void shortLinesStaySeparate() {
        assertEquals("one\ntwo\nthree", TerminalPanel.cleanCopy("  one\n  two\n  three", 40));
    }

    @Test
    void listItemsStaySeparate() {
        var text = "  - first item that fills the whole row\n  - second\n  1. third";
        assertEquals("- first item that fills the whole row\n- second\n1. third", TerminalPanel.cleanCopy(text, 40));
    }

    @Test
    void listItemContinuationJoins() {
        var text = "- first item that fills the whole row\n  and goes on";
        assertEquals("- first item that fills the whole row and goes on", TerminalPanel.cleanCopy(text, 40));
    }

    @Test
    void codeFenceContentUntouched() {
        var text = "```\nlong line that fills the whole row ok\nnext\n```";
        assertEquals(text, TerminalPanel.cleanCopy(text, 40));
    }

    @Test
    void mixedTabAndSpaceIndentIsNotDamaged() {
        assertEquals("\ta\n  b", TerminalPanel.cleanCopy("\ta\n  b"));
        assertEquals("a\n  b", TerminalPanel.cleanCopy("\ta\n\t  b"));
    }
}
