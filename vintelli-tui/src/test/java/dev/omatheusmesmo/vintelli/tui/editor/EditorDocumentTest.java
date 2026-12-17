package dev.omatheusmesmo.vintelli.tui.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorDocumentTest {

    private static final String SAVED = "class Demo {}\n";

    @TempDir
    Path directory;

    @Test
    void aCleanDocumentAnswersDirtyWithoutMaterialisingTheTextAgain() {
        EditorDocument document = new EditorDocument(directory.resolve("Demo.java"), SAVED, SAVED);
        assertFalse(document.dirty());
        int reads = document.textReads();

        assertFalse(document.dirty());
        assertFalse(document.dirty());

        assertEquals(reads, document.textReads(), "an unchanged document answers dirty from its cached revision");
    }

    @Test
    void aCaretMoveThroughTheEditPathKeepsTheCleanAnswerCached() {
        EditorDocument document = new EditorDocument(directory.resolve("Demo.java"), SAVED, SAVED);
        assertFalse(document.dirty());

        document.mutate(() -> document.state().moveCursorRight());
        int reads = document.textReads();

        assertFalse(document.dirty());
        assertEquals(reads, document.textReads(), "a caret move is not an edit, so the answer is reused");
    }

    @Test
    void theDirtyAnswerFollowsEditsUndoRedoAndSave() throws IOException {
        Path file = directory.resolve("Demo.java");
        Files.writeString(file, SAVED);
        EditorDocument document = new EditorDocument(file, SAVED, SAVED);

        document.replaceText("class Changed {}\n");
        assertTrue(document.dirty(), "an edit makes the document dirty");

        assertTrue(document.undo());
        assertFalse(document.dirty(), "undo back to the saved text is clean");

        assertTrue(document.redo());
        assertTrue(document.dirty(), "redo makes the document dirty again");

        document.save();
        assertFalse(document.dirty(), "save makes the text clean");
        assertEquals("class Changed {}\n", Files.readString(file));

        document.replaceText("class Again {}\n");
        assertTrue(document.dirty(), "an edit after save is dirty again");
    }

    @Test
    void recoveredTextIsDirtyAgainstTheSavedText() {
        EditorDocument document = new EditorDocument(directory.resolve("Demo.java"), SAVED, SAVED);
        assertFalse(document.dirty());

        document.recoverText("class Recovered {}\n");

        assertTrue(document.dirty(), "recovered text differs from the file on disk");
    }
}
