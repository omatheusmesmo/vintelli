package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.tui.editor.LineHunks.Hunk;
import dev.omatheusmesmo.vintelli.tui.editor.LineHunks.Kind;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LineHunksTest {

    @Test
    void anAddedLineIsAnAddedHunkOnItsBufferRow() {
        List<Hunk> hunks = LineHunks.between(LineHunks.lines("a\nc\n"), LineHunks.lines("a\nb\nc\n"));

        assertEquals(List.of(new Hunk(Kind.ADDED, 1, 1, List.of())), hunks);
    }

    @Test
    void aModifiedLineKeepsItsOldTextForTheRollback() {
        List<Hunk> hunks = LineHunks.between(LineHunks.lines("a\nb\nc\n"), LineHunks.lines("a\nB\nc\n"));

        assertEquals(List.of(new Hunk(Kind.MODIFIED, 1, 1, List.of("b"))), hunks);
    }

    @Test
    void aDeletedLineIsMarkedOnTheRowThatFollowsIt() {
        List<Hunk> hunks = LineHunks.between(LineHunks.lines("a\nb\nc\n"), LineHunks.lines("a\nc\n"));

        assertEquals(List.of(new Hunk(Kind.DELETED, 1, 0, List.of("b"))), hunks);
        assertEquals(1, hunks.getFirst().markRow(2));
    }

    @Test
    void theThreeKindsOfChangeInOneFileComeInBufferOrder() {
        List<Hunk> hunks = LineHunks.between(LineHunks.lines("alpha\nbeta\nremoved\ngamma\ndelta\nepsilon\n"),
                LineHunks.lines("alpha\nadded\nbeta\ngamma\ndelta-edited\nepsilon\n"));

        assertEquals(List.of(
                new Hunk(Kind.ADDED, 1, 1, List.of()),
                new Hunk(Kind.DELETED, 3, 0, List.of("removed")),
                new Hunk(Kind.MODIFIED, 4, 1, List.of("delta"))), hunks);
    }

    @Test
    void anUnchangedTextHasNoHunks() {
        assertTrue(LineHunks.between(LineHunks.lines("a\nb"), LineHunks.lines("a\nb")).isEmpty());
    }

    @Test
    void revertWritesTheHeadLinesBackIntoTheBuffer() {
        String head = "a\nb\nc\n";
        String buffer = "a\nB\nc\n";
        Hunk modified = LineHunks.between(LineHunks.lines(head), LineHunks.lines(buffer)).getFirst();

        assertEquals(head, LineHunks.revert(buffer, modified));
    }

    @Test
    void revertRemovesAnAddedLineAndPutsADeletedOneBack() {
        Hunk deletion = LineHunks.between(LineHunks.lines("a\nb\nc"), LineHunks.lines("a\nc")).getFirst();
        Hunk addition = LineHunks.between(LineHunks.lines("a\nc"), LineHunks.lines("a\nx\nc")).getFirst();

        assertEquals("a\nb\nc", LineHunks.revert("a\nc", deletion));
        assertEquals("a\nc", LineHunks.revert("a\nx\nc", addition));
    }

    @Test
    void aDeletionAtTheEndOfTheFileIsMarkedOnTheLastRowAndRevertedBelowIt() {
        Hunk deletion = LineHunks.between(LineHunks.lines("a\nb"), LineHunks.lines("a")).getFirst();

        assertEquals(0, deletion.markRow(0));
        assertEquals("a\nb", LineHunks.revert("a", deletion));
    }

    @Test
    void crlfTextAndAnEmptyTextSplitLikeTheEditorDocument() {
        assertEquals(List.of("a", "b"), LineHunks.lines("a\r\nb"));
        assertEquals(List.of(""), LineHunks.lines(""));
        assertEquals(List.of("a", ""), LineHunks.lines("a\n"));
    }

    @Test
    void theNeighbourSearchWrapsAroundTheChanges() {
        List<Hunk> hunks = LineHunks.between(LineHunks.lines("a\nb\nc\nd\ne\n"), LineHunks.lines("A\nb\nc\nD\ne\n"));
        int lastRow = 5;

        assertEquals(1, LineHunks.neighbour(hunks, 0, 1, lastRow));
        assertEquals(0, LineHunks.neighbour(hunks, 3, 1, lastRow));
        assertEquals(0, LineHunks.neighbour(hunks, 3, -1, lastRow));
        assertEquals(1, LineHunks.neighbour(hunks, 0, -1, lastRow));
    }
}
