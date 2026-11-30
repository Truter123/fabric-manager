package com.techsenger.jeditermfx.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PasteSanitiseTest {

    @Test
    void crlfAndLfBecomeCr() {
        assertEquals("a\rb\rc", TerminalPanel.sanitizePaste("a\r\nb\nc"));
    }

    @Test
    void escapeSequencesAreRemovedButTheTextStays() {
        assertEquals("[201~ls", TerminalPanel.sanitizePaste("\u001b[201~ls"));
    }

    @Test
    void tabIsKeptAndOtherControlCharactersGo() {
        assertEquals("a\tb", TerminalPanel.sanitizePaste("a\u0000\tb\u0007\u0003\u007f"));
    }

    @Test
    void bracketedPasteWrapsAMultiLinePaste() {
        var sent = new java.util.ArrayList<String>();
        TerminalPanel.pasteInto("a\r\nb\nc", true, sent::add, () -> sent.add("EMPTY"));
        assertEquals(java.util.List.of("\u001b[200~a\rb\rc\u001b[201~"), sent);
    }

    @Test
    void plainPasteIsNotWrapped() {
        var sent = new java.util.ArrayList<String>();
        TerminalPanel.pasteInto("a\nb", false, sent::add, () -> sent.add("EMPTY"));
        assertEquals(java.util.List.of("a\rb"), sent);
    }

    @Test
    void emptyClipboardCallsTheFeedbackHookAndSendsNothing() {
        var sent = new java.util.ArrayList<String>();
        var hook = new int[1];
        TerminalPanel.pasteInto(null, true, sent::add, () -> hook[0]++);
        TerminalPanel.pasteInto("", true, sent::add, () -> hook[0]++);
        assertEquals(2, hook[0]);
        assertEquals(0, sent.size());
    }
}
