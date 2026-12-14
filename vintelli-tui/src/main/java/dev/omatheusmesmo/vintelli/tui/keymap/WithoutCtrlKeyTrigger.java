package dev.omatheusmesmo.vintelli.tui.keymap;

import dev.tamboui.tui.bindings.InputTrigger;
import dev.tamboui.tui.bindings.KeyTrigger;
import dev.tamboui.tui.event.Event;
import dev.tamboui.tui.event.KeyEvent;

/**
 * A key trigger that refuses Ctrl. A TamboUI {@link KeyTrigger} checks Ctrl only when it asks for it, so a bare
 * {@code Shift+F8} trigger also answers {@code Ctrl+Shift+F8}; this wrapper keeps the chord and its Ctrl variant on
 * different actions.
 */
record WithoutCtrlKeyTrigger(KeyTrigger trigger) implements InputTrigger {
    @Override
    public boolean matches(Event event) {
        return event instanceof KeyEvent keyEvent && !keyEvent.hasCtrl() && trigger.matches(event);
    }

    @Override
    public String describe() {
        return trigger.describe();
    }
}
