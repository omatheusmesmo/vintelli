package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.tui.OverlayKey;
import dev.omatheusmesmo.vintelli.tui.OverlayRegion;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BreakpointsModelTest {

    private final BreakpointsModel model = new BreakpointsModel();

    @Test
    void enterConfirmsTheSelectedRowAndClosesThePopup() {
        model.open(rows(3));
        model.press(OverlayKey.DOWN);

        Optional<BreakpointsModel.Row> chosen = model.press(OverlayKey.ENTER);

        assertEquals("Second.java", chosen.orElseThrow().relativePath());
        assertFalse(model.isOpen());
    }

    @Test
    void aRefreshAfterARemovalKeepsTheSelectionInsideTheShorterList() {
        model.open(rows(3));
        model.press(OverlayKey.DOWN);
        model.press(OverlayKey.DOWN);

        model.refresh(rows(2));

        assertEquals("Second.java", model.selectedRow().orElseThrow().relativePath());
        assertTrue(model.isOpen(), "the popup stays open after a change");
    }

    @Test
    void aClickOnARowConfirmsItAndAClickOutsideClosesThePopup() {
        model.open(rows(5));
        model.layout(new OverlayRegion(0, 0, 40, 10), new OverlayRegion(1, 1, 38, 8));

        Optional<BreakpointsModel.Row> clicked = model.pointer(5, 3, true, 0);

        assertEquals("Third.java", clicked.orElseThrow().relativePath());
        assertFalse(model.isOpen());

        model.open(rows(5));
        model.layout(new OverlayRegion(0, 0, 40, 10), new OverlayRegion(1, 1, 38, 8));
        assertTrue(model.pointer(60, 30, true, 0).isEmpty());
        assertFalse(model.isOpen());
    }

    private static List<BreakpointsModel.Row> rows(int count) {
        String[] names = {"First.java", "Second.java", "Third.java", "Fourth.java", "Fifth.java"};
        return IntStream.range(0, count)
                .mapToObj(index -> new BreakpointsModel.Row(Path.of(names[index]), names[index], index, "line",
                        new DebugCapability.SourceBreakpoint("/project/" + names[index], index + 1)))
                .toList();
    }
}
