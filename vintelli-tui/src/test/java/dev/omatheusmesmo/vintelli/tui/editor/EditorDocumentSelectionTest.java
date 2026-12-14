package dev.omatheusmesmo.vintelli.tui.editor;

import dev.tamboui.style.Style;
import dev.tamboui.widgets.syntax.SyntaxTheme;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorDocumentSelectionTest {

    private static final String CALL = "foo(bar(1), baz)";

    @Test
    void theLanguageServerChainWalksOutwardAndShrinksBackStepByStep() {
        EditorDocument document = documentWithCaretAt(0, 8);
        List<SelectionCursor> chain = List.of(new SelectionCursor(0, 8, 0, 9), new SelectionCursor(0, 4, 0, 10),
                new SelectionCursor(0, 4, 0, 15));

        assertTrue(document.expansionNeedsRanges(), "the first press asks the language server for the chain");
        assertTrue(document.expandSelection(chain));
        assertEquals("1", document.selectedText());
        assertFalse(document.expansionNeedsRanges(), "the walk keeps the chain it was given");
        assertTrue(document.expandSelection(List.of()));
        assertEquals("bar(1)", document.selectedText());
        assertTrue(document.expandSelection(List.of()));
        assertEquals("bar(1), baz", document.selectedText());

        assertTrue(document.shrinkSelection());
        assertEquals("bar(1)", document.selectedText());
        assertTrue(document.shrinkSelection());
        assertEquals("1", document.selectedText());
        assertTrue(document.shrinkSelection());
        assertEquals("", document.selectedText());
        assertFalse(document.shrinkSelection(), "the caret alone is the last step of the shrink");
    }

    @Test
    void withoutAProviderTheFallbackWalksWordBracketsLineAndDocument() {
        EditorDocument document = documentWithCaretAt(0, 8);

        assertTrue(document.expandSelection(List.of()));
        assertEquals("1", document.selectedText());
        assertTrue(document.expandSelection(List.of()));
        assertEquals("bar(1)", document.selectedText());
        assertTrue(document.expandSelection(List.of()));
        assertEquals("bar(1), baz", document.selectedText());
        assertTrue(document.expandSelection(List.of()));
        assertEquals(CALL, document.selectedText());
        assertFalse(document.expandSelection(List.of()), "the whole document is the last step");
        assertEquals(CALL, document.selectedText());
    }

    @Test
    void aCaretMoveOrAnEditEndsTheWalk() {
        EditorDocument document = documentWithCaretAt(0, 8);
        assertTrue(document.expandSelection(List.of()));

        document.goTo(0, 0);
        assertFalse(document.shrinkSelection(), "a caret move leaves nothing to shrink");
        assertTrue(document.expandSelection(List.of()));
        assertEquals("foo", document.selectedText(), "the walk starts again from the new caret");

        document.replaceText("foo(bar(1), baz) ");
        assertFalse(document.shrinkSelection(), "an edit leaves nothing to shrink");
    }

    private static EditorDocument documentWithCaretAt(int row, int column) {
        EditorDocument document = new EditorDocument(Path.of("Demo.java"), CALL);
        document.highlighter().highlight(CALL, "java", Style.EMPTY, SyntaxTheme.DEFAULTS);
        document.position(row, column);
        return document;
    }
}
