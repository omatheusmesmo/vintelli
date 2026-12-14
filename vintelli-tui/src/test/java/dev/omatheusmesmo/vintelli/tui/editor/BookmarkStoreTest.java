package dev.omatheusmesmo.vintelli.tui.editor;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookmarkStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void aBookmarkSurvivesARestartWithItsMnemonicAndDescriptionAndAnOutsideOneIsNotSaved() throws IOException {
        Path project = Files.createDirectories(tempDir.resolve("project")).toRealPath();
        Path main = Files.createDirectories(project.resolve("src")).resolve("Main.java");
        Path outside = Files.writeString(tempDir.resolve("outside.txt"), "outside\n");
        Path storeFile = tempDir.resolve("bookmarks.properties");

        new BookmarkStore(storeFile).save(project, List.of(
                new Bookmark(main, 4, "A", "check: the parser = ok"),
                new Bookmark(main, 0, "", ""),
                new Bookmark(outside, 1, "", "")));

        assertEquals(List.of(new Bookmark(main, 0, "", ""),
                new Bookmark(main, 4, "A", "check: the parser = ok")),
                new BookmarkStore(storeFile).load(project));
    }

    @Test
    void aStoreWrittenForAnotherProjectLoadsNoBookmark() throws IOException {
        Path project = Files.createDirectories(tempDir.resolve("project")).toRealPath();
        Path other = Files.createDirectories(tempDir.resolve("other")).toRealPath();
        Path storeFile = tempDir.resolve("bookmarks.properties");
        new BookmarkStore(storeFile).save(project, List.of(new Bookmark(project.resolve("Main.java"), 2, "", "")));

        assertTrue(new BookmarkStore(storeFile).load(other).isEmpty());
    }

    @Test
    void aBookmarkReachedThroughAProjectSymlinkIsSavedUnderTheRealProject() throws IOException {
        Path project = Files.createDirectories(tempDir.resolve("project")).toRealPath();
        Path main = Files.createDirectories(project.resolve("src")).resolve("Main.java");
        Files.writeString(main, "class Main {}\n");
        Path link = tempDir.resolve("linked-project");
        try {
            Files.createSymbolicLink(link, project);
        } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
            Assumptions.assumeTrue(false, "Symbolic links are unavailable");
        }
        Path storeFile = tempDir.resolve("bookmarks.properties");

        new BookmarkStore(storeFile).save(project, List.of(new Bookmark(link.resolve("src/Main.java"), 3, "", "")));

        assertEquals(List.of(new Bookmark(main, 3, "", "")), new BookmarkStore(storeFile).load(project));
    }

    @Test
    void aBookmarkThroughAProjectSymlinkThatPointsOutsideTheProjectIsNotSaved() throws IOException {
        Path project = Files.createDirectories(tempDir.resolve("project")).toRealPath();
        Path outside = Files.createDirectories(tempDir.resolve("outside")).toRealPath();
        Path secret = Files.writeString(outside.resolve("Secret.java"), "class Secret {}\n");
        try {
            Files.createSymbolicLink(project.resolve("Secret.java"), secret);
        } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
            Assumptions.assumeTrue(false, "Symbolic links are unavailable");
        }
        Path storeFile = tempDir.resolve("bookmarks.properties");

        new BookmarkStore(storeFile).save(project, List.of(new Bookmark(project.resolve("Secret.java"), 0, "", "")));

        assertTrue(new BookmarkStore(storeFile).load(project).isEmpty());
    }

    @Test
    void aBookmarkMovesWithItsLineWhenALineIsInsertedAboveIt() {
        Path file = Path.of("src/Main.java");
        NavigableMap<Integer, Bookmark> bookmarks = new TreeMap<>(Map.of(
                2, new Bookmark(file, 2, "", "c"),
                5, new Bookmark(file, 5, "B", "f")));
        LineShift insertion = LineShift.between("a\nb\nc\nd\ne\nf\ng", "a\nb\nNEW\nc\nd\ne\nf\ng");

        NavigableMap<Integer, Bookmark> moved = BookmarkStore.shifted(bookmarks, insertion);

        assertEquals(List.of(3, 6), List.copyOf(moved.keySet()));
        assertEquals("c", moved.get(3).description());
        assertEquals("B", moved.get(6).mnemonic());
        assertEquals(3, moved.get(3).line());
    }

    @Test
    void aBookmarkOnARemovedLineIsDroppedAndTheOneOnTheLineAfterItMovesUp() {
        Path file = Path.of("src/Main.java");
        NavigableMap<Integer, Bookmark> bookmarks = new TreeMap<>(Map.of(
                1, new Bookmark(file, 1, "", "b"),
                2, new Bookmark(file, 2, "", "c"),
                3, new Bookmark(file, 3, "", "d")));
        LineShift removal = LineShift.between("a\nb\nc\nd", "a\nd");

        NavigableMap<Integer, Bookmark> moved = BookmarkStore.shifted(bookmarks, removal);

        assertEquals(List.of(1), List.copyOf(moved.keySet()));
        assertEquals("d", moved.get(1).description());
    }
}
