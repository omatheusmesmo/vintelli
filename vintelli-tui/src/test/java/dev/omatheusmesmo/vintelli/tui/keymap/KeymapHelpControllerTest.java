package dev.omatheusmesmo.vintelli.tui.keymap;

import dev.omatheusmesmo.vintelli.tui.OverlayKey;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeymapHelpControllerTest {

    private final KeymapHelpController help = new KeymapHelpController(List.of(
            new KeyAction("One", "One"),
            new KeyAction("Two", "Two"),
            new KeyAction("Three", "Three"),
            new KeyAction("Four", "Four")), action -> false);

    @Test
    void openAndCloseSwitchTheStateWithoutAnyKey() {
        assertFalse(help.isOpen());

        help.open();
        assertTrue(help.isOpen());

        help.close();
        assertFalse(help.isOpen());
    }

    @Test
    void escapeAndTheHelpChordCloseTheOverlay() {
        help.open();
        help.press(OverlayKey.ESCAPE, 0, false);
        assertFalse(help.isOpen());

        help.open();
        help.press(OverlayKey.OTHER, 0, true);
        assertFalse(help.isOpen());
    }

    @Test
    void navigationKeysAreSwallowedAndTheOverlayStaysModal() {
        help.open();

        help.press(OverlayKey.DOWN, 0, false);
        help.press(OverlayKey.OTHER, 0, false);

        assertTrue(help.isOpen(), "the help overlay stays modal until Escape or its chord");
    }

    @Test
    void typedTextFiltersByLabelOrIdIgnoringCaseAndCountsTheMatches() {
        KeymapHelpController controller = new KeymapHelpController(List.of(
                new KeyAction("ToggleBreakpoint", "Toggle Breakpoint"),
                new KeyAction("DebugStepOver", "Step Over"),
                new KeyAction("DebugConsole", "Debug Console"),
                new KeyAction("Quit", "Quit")), action -> true);
        controller.open();

        for (char typed : "DEBUG".toCharArray()) {
            controller.press(OverlayKey.TEXT, typed, false);
        }

        assertEquals("DEBUG", controller.filter());
        assertEquals(List.of("DebugStepOver", "DebugConsole"),
                controller.visibleActions().stream().map(KeyAction::id).toList(),
                "an id match counts as well as a label match");
        assertEquals(2, controller.matchCount());
        assertEquals(4, controller.totalCount());
    }

    @Test
    void backspaceErasesTheLastCharacterAndWidensTheFilterAgain() {
        KeymapHelpController controller = new KeymapHelpController(List.of(
                new KeyAction("DebugStepOver", "Step Over"),
                new KeyAction("Quit", "Quit")), action -> true);
        controller.open();
        for (char typed : "debugx".toCharArray()) {
            controller.press(OverlayKey.TEXT, typed, false);
        }
        assertEquals(0, controller.matchCount());

        controller.press(OverlayKey.BACKSPACE, 0, false);

        assertEquals("debug", controller.filter());
        assertEquals(1, controller.matchCount());
    }

    @Test
    void reopeningTheOverlayStartsWithAnEmptyFilter() {
        help.open();
        help.press(OverlayKey.TEXT, 't', false);
        help.close();

        help.open();

        assertEquals("", help.filter());
        assertEquals(4, help.matchCount());
    }

    @Test
    void boundActionsSortBeforeUnboundOnesAndKeepTheCatalogOrderInsideEachGroup() {
        KeymapHelpController controller = new KeymapHelpController(List.of(
                new KeyAction("A", "Alpha"),
                new KeyAction("B", "Bravo"),
                new KeyAction("C", "Charlie"),
                new KeyAction("D", "Delta")), action -> action.id().equals("B") || action.id().equals("D"));

        assertEquals(List.of("B", "D", "A", "C"), controller.actions().stream().map(KeyAction::id).toList());
    }

    @Test
    void thePanelHoldsEveryMatchingActionPlusThePromptAndTheFooterWithAMinimumHeight() {
        assertEquals(8, help.panelHeight());
        assertEquals(6, new KeymapHelpController(List.of(), action -> false).panelHeight());
    }

    @Test
    void actionsThatDoNotFitAreCountedInsteadOfCutOff() {
        assertEquals(2, help.shownActions(2));
        assertEquals(2, help.hiddenActions(2));
        assertEquals(0, help.hiddenActions(10));
    }
}
