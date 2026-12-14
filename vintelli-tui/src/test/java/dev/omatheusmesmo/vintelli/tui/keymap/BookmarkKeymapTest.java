package dev.omatheusmesmo.vintelli.tui.keymap;

import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BookmarkKeymapTest {

    @Test
    void f11TogglesABookmarkAndShiftF11OpensThePopupAndNoOtherActionAnswersEither() {
        KeyEvent toggle = KeyEvent.ofKey(KeyCode.F11, KeyModifiers.NONE);
        KeyEvent popup = KeyEvent.ofKey(KeyCode.F11, KeyModifiers.SHIFT);
        for (KeymapProfile profile : KeymapProfile.values()) {
            for (KeyboardMode mode : KeyboardMode.values()) {
                Keymap keymap = Keymap.ofProfile(profile, mode, List.of());
                assertEquals(Set.of(KeyActions.TOGGLE_BOOKMARK), answering(keymap, toggle),
                        profile.displayName() + " in " + mode + " mode: F11 must toggle a bookmark only");
                assertEquals(Set.of(KeyActions.SHOW_BOOKMARKS), answering(keymap, popup),
                        profile.displayName() + " in " + mode + " mode: Shift+F11 must open the bookmarks only");
            }
        }
    }

    private static Set<String> answering(Keymap keymap, KeyEvent event) {
        Set<String> answering = new LinkedHashSet<>();
        for (KeyAction action : keymap.actions()) {
            if (keymap.matches(event, action.id())) {
                answering.add(action.id());
            }
        }
        return answering;
    }
}
