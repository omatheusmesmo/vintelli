package dev.omatheusmesmo.vintelli.tui.keymap;

import dev.omatheusmesmo.vintelli.tui.ToolWindow;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Modifier;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.CharWidth;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeymapHelpOverlayTest {

    private final Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, List.<ToolWindow>of());
    private final KeymapHelpOverlay overlay = new KeymapHelpOverlay(keymap);

    @Test
    void openAndCloseSwitchTheStateWithoutAnyKey() {
        assertFalse(overlay.isOpen());

        overlay.open();
        assertTrue(overlay.isOpen());

        overlay.close();
        assertFalse(overlay.isOpen());
    }

    @Test
    void escapeClosesTheOverlay() {
        overlay.open();

        overlay.handleKey(KeyEvent.ofKey(KeyCode.ESCAPE));

        assertFalse(overlay.isOpen());
    }

    @Test
    void theKeymapHelpChordClosesTheOverlayItOpened() {
        overlay.open();

        overlay.handleKey(KeyEvent.ofKey(KeyCode.F1));

        assertFalse(overlay.isOpen());
    }

    @Test
    void otherKeysAreSwallowedAndTheOverlayStaysOpen() {
        overlay.open();

        overlay.handleKey(KeyEvent.ofChar('a'));
        overlay.handleKey(KeyEvent.ofKey(KeyCode.DOWN));

        assertTrue(overlay.isOpen(), "the help overlay stays modal until Escape or its chord");
    }

    @Test
    void aWideActionNameIsCutByCellsSoTheChordStaysAtTheRightEdge() {
        String label = "名前".repeat(20);
        String chord = "Ctrl+Shift+F";

        OverlayPanel.ChordRow row = OverlayPanel.ChordRow.fit(label, chord, "", 40);

        assertTrue(row.label().endsWith("…"), "a cut name says it is cut: " + row.label());
        assertEquals(40, CharWidth.of(" " + row.label() + row.filler() + row.chord()),
                "the chord ends at the right edge of the row");
    }

    @Test
    void anActionNameWithACharacterOutsideTheBmpIsNeverSplit() {
        String label = "a".repeat(10) + "🔧" + "b".repeat(10);

        OverlayPanel.ChordRow row = OverlayPanel.ChordRow.fit(label, "F1", "", 15);

        assertEquals("a".repeat(10) + "…", row.label());
        assertEquals("F1", row.chord());
    }

    @Test
    void typingFiltersTheRowsByLabelOrIdAndTheFooterCountsThem() {
        overlay.open();
        for (char typed : "debug".toCharArray()) {
            overlay.handleKey(KeyEvent.ofChar(typed));
        }
        int matching = (int) keymap.actions().stream().filter(action -> containsDebug(action)).count();
        Rect area = new Rect(0, 0, 80, 130);

        List<String> lines = renderLines(area);

        assertTrue(matching > 0 && matching < keymap.actions().size());
        assertTrue(lines.stream().anyMatch(line -> line.contains("> debug")), "the filter is shown in the prompt");
        assertTrue(lines.stream().anyMatch(line -> line.contains(matching + " of " + keymap.actions().size() + " actions")),
                "the footer counts the matching and the total actions");
        assertTrue(keymap.actions().stream().filter(this::containsDebug)
                .allMatch(action -> lines.stream().anyMatch(line -> line.contains(action.label()))),
                "every matching row is rendered");
        assertFalse(lines.stream().anyMatch(line -> line.contains("Keymap Help")),
                "a row that does not match the filter is not rendered");
    }

    @Test
    void theFooterCountsEveryActionWhileTheFilterIsEmpty() {
        overlay.open();

        List<String> lines = renderLines(new Rect(0, 0, 80, 130));

        assertTrue(lines.stream().anyMatch(line -> line.contains(keymap.actions().size() + " of "
                + keymap.actions().size() + " actions")), "the footer shows n of m with n equal to m");
    }

    @Test
    void aBoundActionIsListedBeforeAnUnboundOne() {
        overlay.open();

        List<String> lines = renderLines(new Rect(0, 0, 80, 130));

        assertTrue(rowIndex(lines, "Quit") < rowIndex(lines, "Open Settings"),
                "Quit is bound and Open Settings is not, so Quit comes first");
    }

    @Test
    void anUnboundActionShowsADimDashAndNoUnboundWord() {
        overlay.open();
        Rect area = new Rect(0, 0, 80, 130);
        Buffer buffer = renderBuffer(area);
        List<String> lines = renderLines(area);
        int row = rowIndex(lines, "Open Settings");
        int hint = lines.get(row).indexOf("(IntelliJ: Ctrl+Alt+S)");

        assertFalse(lines.get(row).contains("unbound"), lines.get(row));
        assertEquals("-", buffer.get(hint - 2, row).symbol(), "the chord column shows a dash for an unbound action");
        assertTrue(buffer.get(hint - 2, row).style().addModifiers().contains(Modifier.DIM),
                "the dash is dim");
    }

    private boolean containsDebug(KeyAction action) {
        return action.label().toLowerCase(Locale.ROOT).contains("debug")
                || action.id().toLowerCase(Locale.ROOT).contains("debug");
    }

    private int rowIndex(List<String> lines, String label) {
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).contains(label)) {
                return index;
            }
        }
        throw new AssertionError("no help row for " + label + " in " + lines);
    }

    private Buffer renderBuffer(Rect area) {
        Buffer buffer = Buffer.empty(area);
        overlay.render(Frame.forTesting(buffer), area);
        return buffer;
    }

    private List<String> renderLines(Rect area) {
        Buffer buffer = renderBuffer(area);
        List<String> lines = new ArrayList<>();
        for (int y = 0; y < area.height(); y++) {
            StringBuilder text = new StringBuilder();
            for (int x = 0; x < area.width(); x++) {
                text.append(buffer.get(x, y).symbol());
            }
            lines.add(text.toString());
        }
        return lines;
    }
}
