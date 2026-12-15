package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.EditorBridge;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorSessionStoreTest {

    @TempDir
    Path temporary;

    @Test
    void discardingUnsavedFilesRemovesTheirRecoveryEntryFromTheSessionFile() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        Path file = project.resolve("Notes.txt");
        Files.writeString(file, "saved\n");
        Path sessionFile = temporary.resolve("editor-tabs/session.properties");
        BuiltinEditor editor = new BuiltinEditor(project, sessionFile, () -> null);
        editor.restoreSession();
        assertFalse(editor.open(new EditorBridge.OpenRequest(file, 0)).isFailure());
        editor.insert("unsaved ");
        editor.persist();
        assertTrue(load(sessionFile).getProperty("tab.0.recovery", "").contains("unsaved"),
                "the recovery text is kept while the edit is unsaved");

        editor.discardUnsaved();

        Properties after = load(sessionFile);
        assertEquals("0", after.getProperty("count"));
        assertNull(after.getProperty("tab.0.recovery"));
        assertEquals("saved\n", Files.readString(file), "discarding never writes the unsaved text to disk");
    }

    @Test
    void savingUnsavedFilesWritesThemAndLeavesNoRecoveryEntry() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        Path file = project.resolve("Draft.txt");
        Files.writeString(file, "saved\n");
        Path sessionFile = temporary.resolve("editor-tabs/session.properties");
        BuiltinEditor editor = new BuiltinEditor(project, sessionFile, () -> null);
        editor.restoreSession();
        assertFalse(editor.open(new EditorBridge.OpenRequest(file, 0)).isFailure());
        editor.insert("new ");

        assertEquals(1, editor.unsavedFileCount());
        assertEquals(0, editor.saveUnsaved());

        assertEquals(0, editor.unsavedFileCount());
        assertTrue(Files.readString(file).startsWith("new "), "saving writes the buffer to disk");
        assertNull(load(sessionFile).getProperty("tab.0.recovery"));
    }

    private static Properties load(Path sessionFile) throws Exception {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(sessionFile, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }
}
