package dev.omatheusmesmo.vintelli.tui.keymap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import org.junit.jupiter.api.Test;

import java.util.List;

/** File Structure is Ctrl+F12 in the intellij profile, and Ctrl+Shift+F12 stays with the debug overlay. */
class FileStructureKeymapTest {

    private static final Keymap INTELLIJ = Keymap.ofProfile(KeymapProfile.INTELLIJ, List.of());
    private static final Keymap VIM = Keymap.ofProfile(KeymapProfile.VIM, List.of());

    @Test
    void ctrlF12RunsFileStructureInTheIntellijProfileOnly() {
        KeyEvent chord = KeyEvent.ofKey(KeyCode.F12, KeyModifiers.CTRL);

        assertTrue(INTELLIJ.matches(chord, KeyActions.FILE_STRUCTURE));
        assertFalse(VIM.matches(chord, KeyActions.FILE_STRUCTURE));
    }

    @Test
    void theChordIsExactAboutItsModifiers() {
        assertFalse(INTELLIJ.matches(KeyEvent.ofKey(KeyCode.F12, KeyModifiers.of(true, false, true)),
                KeyActions.FILE_STRUCTURE));
        assertFalse(INTELLIJ.matches(KeyEvent.ofKey(KeyCode.F12), KeyActions.FILE_STRUCTURE));
        assertFalse(INTELLIJ.matches(KeyEvent.ofKey(KeyCode.F12, KeyModifiers.ALT), KeyActions.FILE_STRUCTURE));
    }
}
