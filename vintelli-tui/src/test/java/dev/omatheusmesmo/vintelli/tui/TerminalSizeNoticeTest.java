package dev.omatheusmesmo.vintelli.tui;

import dev.tamboui.layout.Rect;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerminalSizeNoticeTest {

    @Test
    void theNoticeReplacesTheLayoutOnlyBelowSixtyColumnsOrTwentyRows() {
        assertTrue(TerminalSizeNotice.tooSmall(new Rect(0, 0, 59, 20)));
        assertTrue(TerminalSizeNotice.tooSmall(new Rect(0, 0, 60, 19)));
        assertFalse(TerminalSizeNotice.tooSmall(new Rect(0, 0, 60, 20)));
        assertFalse(TerminalSizeNotice.tooSmall(new Rect(0, 0, 80, 24)));
    }
}
