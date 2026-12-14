package dev.omatheusmesmo.vintelli.tui.editor;

import dev.tamboui.layout.Rect;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VcsChangePopupTest {

    private static final Rect NARROW = new Rect(0, 0, 24, 12);

    @Test
    void aClickOnTheVisiblePartOfAClippedActionSelectsIt() {
        Rect popup = VcsChangePopup.rect(NARROW, model());
        int row = popup.bottom() - 1;

        assertEquals(Optional.of(VcsChangePopup.Action.ROLLBACK), VcsChangePopup.actionAt(popup, cell(popup, 0), row));
        assertEquals(Optional.of(VcsChangePopup.Action.PREVIOUS), VcsChangePopup.actionAt(popup, cell(popup, 15), row));
        assertEquals(Optional.of(VcsChangePopup.Action.PREVIOUS), VcsChangePopup.actionAt(popup, cell(popup, 19), row));
    }

    @Test
    void aClickPastTheVisibleEndOfTheActionRowSelectsNothing() {
        Rect popup = VcsChangePopup.rect(NARROW, model());
        int row = popup.bottom() - 1;

        assertEquals(Optional.empty(), VcsChangePopup.actionAt(popup, cell(popup, 20), row));
        assertEquals(Optional.empty(), VcsChangePopup.actionAt(popup, cell(popup, 25), row));
        assertEquals(Optional.empty(), VcsChangePopup.actionAt(popup, cell(popup, 12), row));
    }

    private static int cell(Rect popup, int column) {
        return popup.x() + 1 + column;
    }

    private static VcsChangePopup.Model model() {
        return new VcsChangePopup.Model("Changes.txt",
                new LineHunks.Hunk(LineHunks.Kind.MODIFIED, 0, 1, List.of("old")), 0, 1);
    }
}
