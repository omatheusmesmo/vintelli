package dev.omatheusmesmo.vintelli.tui.keymap;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Quick Definition answers to Alt+Space in every profile, and to Ctrl+Shift+I in the intellij profile under the Kitty
 * keyboard protocol.
 */
class QuickDefinitionKeymapTest {

    private static final Keymap INTELLIJ = Keymap.ofProfile(KeymapProfile.INTELLIJ, List.of());
    private static final Keymap VIM = Keymap.ofProfile(KeymapProfile.VIM, List.of());

    @Test
    void altSpaceRunsQuickDefinitionInBothProfiles() {
        KeyEvent altSpace = KeyEvent.ofChar(' ', KeyModifiers.ALT);

        assertTrue(INTELLIJ.matches(altSpace, KeyActions.QUICK_DEFINITION));
        assertTrue(VIM.matches(altSpace, KeyActions.QUICK_DEFINITION));
    }

    @Test
    void ctrlShiftIRunsQuickDefinitionInTheIntellijProfile() {
        KeyEvent chord = KeyEvent.ofChar('i', KeyModifiers.of(true, false, true));

        assertTrue(INTELLIJ.matches(chord, KeyActions.QUICK_DEFINITION));
    }
}
