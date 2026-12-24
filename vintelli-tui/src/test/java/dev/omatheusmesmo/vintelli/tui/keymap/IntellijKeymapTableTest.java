package dev.omatheusmesmo.vintelli.tui.keymap;

import dev.omatheusmesmo.vintelli.tui.AcpAgentsToolWindow;
import dev.omatheusmesmo.vintelli.tui.DebugToolWindow;
import dev.omatheusmesmo.vintelli.tui.ProblemsToolWindow;
import dev.omatheusmesmo.vintelli.tui.maven.MavenToolWindow;
import dev.omatheusmesmo.vintelli.tui.RunToolWindow;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.omatheusmesmo.vintelli.tui.StructureToolWindow;
import dev.omatheusmesmo.vintelli.tui.TerminalToolWindow;
import dev.omatheusmesmo.vintelli.tui.ToolWindow;
import dev.omatheusmesmo.vintelli.tui.UiWorkQueue;
import dev.tamboui.tui.bindings.DefaultBindings;
import dev.tamboui.tui.bindings.InputTrigger;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntellijKeymapTableTest {

    /**
     * Ctrl+@ is the NUL byte some terminals send for Ctrl+Space, so it is the same key as the IntelliJ chord.
     */
    private static final String CTRL_AT_ALIAS = "Ctrl+@";
    private static final List<ToolWindow> WINDOWS = windowList();
    private static final Keymap KEYMAP = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
    private static final KeymapTable TABLE = KeymapTable.load();
    private static final Set<String> CATALOG_IDS = KEYMAP.actions().stream().map(KeyAction::id)
            .collect(Collectors.toSet());
    private static final Map<String, Set<String>> BOUND_CHORDS = boundChordsByAction();
    private static final Map<String, Set<String>> ACTIONS_BY_CHORD = actionsByChord();
    private static final Map<String, Set<String>> SHARED_CHORDS_BY_DESIGN = Map.ofEntries(
            Map.entry("enter", Set.of("select", "confirm", "editor_open")),
            Map.entry("kp_enter", Set.of("select", "confirm")),
            Map.entry("ctrl+c", Set.of("quit", "editor_copy")),
            Map.entry("delete", Set.of("deleteForward", "project_delete")),
            Map.entry("ctrl+shift+kp_add", Set.of("editor_unfoldAll", "project_expand_all")),
            Map.entry("ctrl+shift+kp_subtract", Set.of("editor_foldAll", "project_collapse_all")),
            Map.entry("f7", Set.of("debug.step-into", "project_new_file", "diff_nextHunk")),
            Map.entry("f9", Set.of("debug.resume", "project_new_directory")),
            Map.entry("mouse.scroll_up", Set.of("scroll", "scrollUp")),
            Map.entry("mouse.scroll_down", Set.of("scroll", "scrollDown")),
            Map.entry("mouse.scroll_left", Set.of("scroll", "scrollLeft")),
            Map.entry("mouse.scroll_right", Set.of("scroll", "scrollRight")),
            Map.entry("shift+f6", Set.of("project_rename", "editor_rename")),
            Map.entry("shift+f7", Set.of("debug.smart-step-into", "diff_previousHunk")));

    private static List<ToolWindow> windowList() {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        RunToolWindow run = new RunToolWindow(() -> themes);
        return List.of(run, new DebugToolWindow(() -> themes, run, new UiWorkQueue()),
                new TerminalToolWindow(() -> themes),
                new ProblemsToolWindow(() -> themes), new AcpAgentsToolWindow(() -> themes),
                new StructureToolWindow(themes), new MavenToolWindow(() -> themes, Path.of(".")));
    }

    @Test
    void everyBoundActionHasARow() {
        for (Map.Entry<String, Set<String>> bound : BOUND_CHORDS.entrySet()) {
            assertNotNull(TABLE.rowOf(bound.getKey()), "bound action '" + bound.getKey() + "' has no row in "
                    + KeymapTable.RESOURCE + " (chords " + bound.getValue() + ")");
        }
    }

    @Test
    void everyCatalogActionHasARow() {
        for (KeyAction action : KEYMAP.actions()) {
            assertNotNull(TABLE.rowOf(action.id()), "catalog action '" + action.id() + "' has no row in "
                    + KeymapTable.RESOURCE + "; add one with its IntelliJ chord and status");
        }
    }

    @Test
    void everyRowNamesAKnownActionWithTheChordsTheProfileBinds() {
        for (KeymapTable.Row row : TABLE.rows()) {
            assertTrue(CATALOG_IDS.contains(row.actionId()) || BOUND_CHORDS.containsKey(row.actionId()),
                    "row '" + row.actionId() + "' names an action neither the catalog nor the profile has");
            Set<String> bound = BOUND_CHORDS.getOrDefault(row.actionId(), new TreeSet<>());
            assertEquals(normalized(bound), normalized(row.activeChords()), "row '" + row.actionId()
                    + "' lists chords " + row.activeChords() + " but the profile binds " + bound
                    + " (no chords when the profile leaves the action unbound)");
        }
    }

    @Test
    void vintelliOnlyRowsHaveNoIntellijChord() {
        for (KeymapTable.Row row : TABLE.rows()) {
            if (row.status() == KeymapTable.Status.VINTELLI_ONLY) {
                assertTrue(row.intellijChords().isEmpty(), "row '" + row.actionId() + "' is vintelli-only but lists "
                        + row.intellijChords());
            }
        }
    }

    @Test
    void sameRowsMatchIntelliJAndDifferentRowsDoNot() {
        for (KeymapTable.Row row : TABLE.rows()) {
            if (row.status() == KeymapTable.Status.SAME) {
                assertFalse(row.intellijChords().isEmpty(), "row '" + row.actionId() + "' is same but has no IntelliJ chord");
                assertEquals(normalized(row.intellijChords()), withoutAliases(row.activeChords()), "row '"
                        + row.actionId() + "' says same but the active chord " + row.activeChords()
                        + " differs from IntelliJ's " + row.intellijChords());
            } else if (row.status() == KeymapTable.Status.DIFFERENT) {
                assertFalse(row.intellijChords().isEmpty(), "row '" + row.actionId() + "' is different but has no IntelliJ chord");
                assertNotEquals(normalized(row.intellijChords()), normalized(row.activeChords()),
                        "row '" + row.actionId() + "' says different but both chords are " + row.activeChords());
            }
        }
    }

    @Test
    void noChordIsBoundToTwoActionsOutsideTheSharedChordsByDesign() {
        Map<String, Set<String>> shared = new TreeMap<>();
        ACTIONS_BY_CHORD.forEach((chord, actions) -> {
            if (actions.size() > 1) {
                shared.put(chord, actions);
            }
        });
        assertEquals(SHARED_CHORDS_BY_DESIGN, shared, "chords bound to more than one action differ from the "
                + "documented shared chords (key: chord, value: actions that share it)");
    }

    @Test
    void everyDifferentOrNotDeliverableOrVintelliOnlyRowExplainsItself() {
        for (KeymapTable.Row row : TABLE.rows()) {
            if (row.status() != KeymapTable.Status.SAME) {
                assertFalse(row.reason().isBlank(), "row '" + row.actionId() + "' has status "
                        + row.status().wireName() + " but no reason");
            }
        }
    }

    @Test
    void toolWindowActivationRowsMatchTheChordsKeymapReallyBinds() {
        for (ToolWindow window : WINDOWS) {
            String actionId = KeyActions.activateToolWindow(window.id());
            KeymapTable.Row row = TABLE.rowOf(actionId);
            assertNotNull(row, "no row for " + actionId);
            Set<String> bound = boundChordsOf(actionId);
            assertFalse(bound.isEmpty(), actionId + " binds no chord");
            assertEquals(normalized(bound), normalized(row.activeChords()), "row '" + actionId + "' lists "
                    + row.activeChords() + " but Keymap binds " + bound);
            Set<String> expected = new TreeSet<>(Set.of("Alt+" + window.shortcut(), String.valueOf(window.shortcut())));
            window.extraChord().ifPresent(chord -> expected.add(chord.describe()));
            assertEquals(normalized(expected), normalized(bound),
                    actionId + " must bind Alt+<shortcut>, the bare shortcut and its extra chord");
        }
    }

    @Test
    void eachWindowOpensWithItsIntelliJChordInTheDefaultProfile() {
        assertTrue(KEYMAP.matches(KeyEvent.ofChar('1', KeyModifiers.ALT), KeyActions.ACTIVATE_PROJECT),
                "Alt+1 shows the Project pane");
        assertTrue(KEYMAP.matches(KeyEvent.ofChar('4', KeyModifiers.ALT), KeyActions.activateToolWindow("run")),
                "Alt+4 opens Run");
        assertTrue(KEYMAP.matches(KeyEvent.ofChar('6', KeyModifiers.ALT), KeyActions.activateToolWindow("problems")),
                "Alt+6 opens Problems");
        assertTrue(KEYMAP.matches(KeyEvent.ofChar('7', KeyModifiers.ALT), KeyActions.activateToolWindow("structure")),
                "Alt+7 opens Structure");
        assertTrue(KEYMAP.matches(KeyEvent.ofKey(KeyCode.F12, KeyModifiers.ALT), KeyActions.activateToolWindow("terminal")),
                "Alt+F12 opens Terminal");
        assertTrue(KEYMAP.matches(KeyEvent.ofChar('8', KeyModifiers.ALT), KeyActions.activateToolWindow("acp.agents")),
                "ACP Agents takes the number 8, a number IntelliJ does not give a window we ship");
        assertTrue(KEYMAP.matches(KeyEvent.ofChar('9', KeyModifiers.ALT), KeyActions.activateToolWindow("maven")),
                "Maven takes the number 9, a number IntelliJ does not give a window we ship");
    }

    /**
     * The bare digit of a tool window is the Vintelli shortcut for while no
     * input has focus, and a keypad twin (a keypad key without modifiers, such
     * as KP_UP) is the same key as its main key, not an IntelliJ chord, so a
     * same row compares the other active chords with IntelliJ's.
     */
    private static Set<String> withoutAliases(Collection<String> chords) {
        return normalized(chords.stream()
                .filter(chord -> !chord.matches("[0-9]") && !chord.startsWith("KP_") && !CTRL_AT_ALIAS.equals(chord))
                .toList());
    }

    private static Map<String, Set<String>> boundChordsByAction() {
        Map<String, Set<String>> bound = new TreeMap<>();
        for (String bindingName : ((DefaultBindings) KEYMAP.bindings()).actions()) {
            String actionId = actionIdOf(bindingName);
            bound.put(actionId, boundChordsOf(actionId));
        }
        return bound;
    }

    private static Map<String, Set<String>> actionsByChord() {
        Map<String, Set<String>> actionsByChord = new LinkedHashMap<>();
        BOUND_CHORDS.forEach((actionId, chords) -> {
            for (String chord : chords) {
                actionsByChord.computeIfAbsent(chord.toLowerCase(Locale.ROOT), key -> new TreeSet<>()).add(actionId);
            }
        });
        return actionsByChord;
    }

    private static String actionIdOf(String bindingName) {
        for (KeyAction action : KEYMAP.actions()) {
            if (Keymap.bindingName(action.id()).equals(bindingName)) {
                return action.id();
            }
        }
        return bindingName;
    }

    private static Set<String> boundChordsOf(String actionId) {
        Set<String> chords = new TreeSet<>();
        for (InputTrigger trigger : KEYMAP.bindings().triggersFor(Keymap.bindingName(actionId))) {
            chords.add(trigger.describe());
        }
        return chords;
    }

    private static Set<String> normalized(Collection<String> chords) {
        Set<String> normalized = new TreeSet<>();
        for (String chord : chords) {
            normalized.add(chord.toLowerCase(Locale.ROOT));
        }
        return normalized;
    }
}
