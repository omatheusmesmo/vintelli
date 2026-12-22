package dev.omatheusmesmo.vintelli.tui;

import java.util.Comparator;
import java.util.List;

import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugFrame;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.DebugSession;
import dev.omatheusmesmo.vintelli.api.capability.DebugCapability.StepInTarget;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge;

/**
 * The open Smart Step Into choice: the calls of one stop, from left to right, and the selected one. It is
 * only valid for the stop it was read from.
 */
final class SmartStepInto {

    private final DebugSession session;
    private final long generation;
    private final DebugFrame frame;
    private final List<StepInTarget> targets;
    private final EditorBridge editor;
    private volatile int selected;

    SmartStepInto(DebugSession session, long generation, DebugFrame frame, List<StepInTarget> targets,
            EditorBridge editor) {
        this.session = session;
        this.generation = generation;
        this.frame = frame;
        this.targets = targets.stream()
                .sorted(Comparator.comparingInt(StepInTarget::line).thenComparingInt(StepInTarget::column)).toList();
        this.editor = editor;
    }

    DebugSession session() {
        return session;
    }

    boolean current(DebugSession active) {
        return session == active && session.inspectionGeneration() == generation
                && session.snapshot().state() == DebugCapability.State.STOPPED;
    }

    void move(int delta) {
        selected = Math.floorMod(selected + delta, targets.size());
        show();
    }

    void select(int index) {
        if (index >= 0 && index < targets.size()) {
            selected = index;
        }
    }

    StepInTarget selectedTarget() {
        return targets.get(selected);
    }

    void show() {
        if (editor != null) {
            editor.showStepTargets(frame, targets, selected);
        }
    }

    void clear() {
        if (editor != null) {
            editor.clearStepTargets();
        }
    }

    String hint() {
        return "Smart Step Into: " + selectedTarget().label() + " (" + (selected + 1) + " of " + targets.size()
                + "); Left/Right or Tab select, Enter steps into, Esc cancels";
    }
}
