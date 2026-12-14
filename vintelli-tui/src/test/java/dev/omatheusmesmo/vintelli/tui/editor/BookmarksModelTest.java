package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.tui.OverlayKey;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookmarksModelTest {

    private static final Path MAIN = Path.of("src/Main.java");
    private static final Path UTIL = Path.of("src/Util.java");

    private static BookmarksModel.Row row(Path file, int line, String mnemonic, String description, String source) {
        return new BookmarksModel.Row(file, line, mnemonic, description, file + ":" + (line + 1), source);
    }

    @Test
    void typingFiltersTheRowsAndEnterChoosesTheSelectedBookmark() {
        BookmarksModel.Row main = row(MAIN, 4, "A", "", "int x = 1;");
        BookmarksModel.Row util = row(UTIL, 0, "", "", "class Util {}");
        BookmarksModel model = new BookmarksModel();
        model.open(List.of(main, util));

        for (char letter : "util".toCharArray()) {
            model.press(OverlayKey.TEXT, letter);
        }

        assertEquals(List.of(util), model.view().rows());
        assertEquals(Optional.of(new BookmarksModel.Choice(BookmarksModel.Command.OPEN, util, "")),
                model.press(OverlayKey.ENTER, 0));
        assertFalse(model.isOpen());
    }

    @Test
    void f2EditsTheDescriptionAndEnterSavesItWhileEscapeKeepsThePopupAndTheOldText() {
        BookmarksModel.Row main = row(MAIN, 4, "", "old", "int x = 1;");
        BookmarksModel model = new BookmarksModel();
        model.open(List.of(main));

        model.startDescription();
        model.press(OverlayKey.TEXT, '!');
        assertEquals(Optional.empty(), model.press(OverlayKey.ESCAPE, 0));
        assertTrue(model.isOpen());
        assertFalse(model.view().describing());

        model.startDescription();
        model.press(OverlayKey.TEXT, '?');
        assertEquals(Optional.of(new BookmarksModel.Choice(BookmarksModel.Command.DESCRIBE, main, "old?")),
                model.press(OverlayKey.ENTER, 0));
    }

    @Test
    void deleteChoosesTheSelectedBookmarkUnlessADescriptionIsBeingEdited() {
        BookmarksModel.Row main = row(MAIN, 4, "", "", "int x = 1;");
        BookmarksModel model = new BookmarksModel();
        model.open(List.of(main));

        model.startDescription();
        assertEquals(Optional.empty(), model.remove());
        model.press(OverlayKey.ESCAPE, 0);

        assertEquals(Optional.of(new BookmarksModel.Choice(BookmarksModel.Command.REMOVE, main, "")), model.remove());
    }
}
