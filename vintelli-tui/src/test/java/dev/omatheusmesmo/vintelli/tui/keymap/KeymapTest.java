package dev.omatheusmesmo.vintelli.tui.keymap;

import dev.omatheusmesmo.vintelli.tui.AcpAgentsToolWindow;
import dev.omatheusmesmo.vintelli.tui.FindToolWindow;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.omatheusmesmo.vintelli.tui.ProblemsToolWindow;
import dev.omatheusmesmo.vintelli.tui.RunToolWindow;
import dev.omatheusmesmo.vintelli.tui.TerminalToolWindow;
import dev.omatheusmesmo.vintelli.tui.ToolWindow;
import dev.tamboui.terminal.KeyboardProtocol;
import dev.tamboui.tui.bindings.Actions;
import dev.tamboui.tui.bindings.Bindings;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.event.KeyEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static dev.omatheusmesmo.vintelli.tui.keymap.KeyActions.KEYMAP_HELP;
import static dev.omatheusmesmo.vintelli.tui.keymap.KeyActions.MOVE_DOWN;
import static dev.omatheusmesmo.vintelli.tui.keymap.KeyActions.MOVE_UP;
import static dev.omatheusmesmo.vintelli.tui.keymap.KeyActions.QUIT;
import static dev.omatheusmesmo.vintelli.tui.keymap.KeyActions.SEARCH_EVERYWHERE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeymapTest {

    private static final List<ToolWindow> WINDOWS = windowList();
    private static final KeyModifiers CTRL_SHIFT = KeyModifiers.of(true, false, true);
    private static final KeyModifiers CTRL_ALT = KeyModifiers.of(true, true, false);

    private static List<ToolWindow> windowList() {
        ShellThemes themes = themes();
        return List.of(new RunToolWindow(() -> themes), new TerminalToolWindow(() -> themes), new ProblemsToolWindow(() -> themes),
                new AcpAgentsToolWindow(() -> themes));
    }

    private static ShellThemes themes() {
        return new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
    }

    @Test
    void aToolWindowWithoutAShortcutGetsNoChordAndLeavesTheNulCharacterUnbound() {
        FindToolWindow find = new FindToolWindow(() -> themes());
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, List.of(find));

        assertFalse(keymap.isBound(KeyActions.activateToolWindow("find")));
        assertFalse(keymap.matches(KeyEvent.ofChar('\0', KeyModifiers.ALT), KeyActions.activateToolWindow("find")));
        assertFalse(keymap.matches(KeyEvent.ofChar('\0'), KeyActions.activateToolWindow("find")));
    }

    @Test
    void bindsAnActivationActionPerToolWindowToItsAltChord() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertTrue(keymap.matches(keypress('p', KeyModifiers.CTRL), SEARCH_EVERYWHERE),
                "Ctrl+P must open the command palette (Search Everywhere stand-in)");
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F1), KEYMAP_HELP),
                "F1 must open the keymap help overlay");
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F5), KeyActions.PROJECT_REFRESH),
                "F5 refreshes the project tree");
        assertTrue(keymap.matches(actionChord('1'), KeyActions.ACTIVATE_PROJECT));
        assertTrue(keymap.matches(actionChord('4'), KeyActions.activateToolWindow("run")));
        assertTrue(keymap.matches(actionChord('2'), KeyActions.activateToolWindow("terminal")));
        assertTrue(keymap.matches(actionChord('6'), KeyActions.activateToolWindow("problems")));
        assertTrue(keymap.matches(actionChord('8'), KeyActions.activateToolWindow("acp.agents")));
        assertTrue(keymap.matches(keypress('c', KeyModifiers.CTRL), QUIT));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F8, KeyModifiers.CTRL), KeyActions.TOGGLE_BREAKPOINT));
        assertTrue(keymap.matchesReserved(KeyEvent.ofKey(KeyCode.F8, KeyModifiers.CTRL), KeyActions.TOGGLE_BREAKPOINT));
        assertFalse(keymap.matches(keypress('b', KeyModifiers.CTRL), KeyActions.TOGGLE_BREAKPOINT),
                "Ctrl+B is Go to Declaration in the intellij profile");
    }

    @Test
    void ctrlShiftF8ViewsBreakpointsAndIsNotTheToggleOrTheStepOutChord() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        KeyEvent ctrlShiftF8 = KeyEvent.ofKey(KeyCode.F8, CTRL_SHIFT);

        assertTrue(keymap.matches(ctrlShiftF8, KeyActions.DEBUG_VIEW_BREAKPOINTS));
        assertFalse(keymap.matches(ctrlShiftF8, KeyActions.TOGGLE_BREAKPOINT),
                "Ctrl+Shift+F8 must not also toggle the breakpoint on Ctrl+F8");
        assertFalse(keymap.matches(ctrlShiftF8, KeyActions.DEBUG_STEP_OUT),
                "Ctrl+Shift+F8 must not also step out on Shift+F8");
        assertFalse(keymap.matches(KeyEvent.ofKey(KeyCode.F8, KeyModifiers.CTRL), KeyActions.DEBUG_VIEW_BREAKPOINTS));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F8, KeyModifiers.of(false, false, true)),
                KeyActions.DEBUG_STEP_OUT));
    }

    @Test
    void terminalOpensWithAltF12AndKeepsAltTwoAsASecondBinding() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F12, KeyModifiers.ALT), KeyActions.activateToolWindow("terminal")),
                "Alt+F12 is the IntelliJ chord of the Terminal tool window");
        assertTrue(keymap.matchesReserved(KeyEvent.ofKey(KeyCode.F12, KeyModifiers.ALT), KeyActions.activateToolWindow("terminal")),
                "Alt+F12 survives a capturing terminal, so the shell can switch away from it");
        assertTrue(keymap.matches(actionChord('2'), KeyActions.activateToolWindow("terminal")),
                "Alt+2 stays as the second binding of the Terminal window");
        assertTrue(keymap.matches(keypress('b', KeyModifiers.CTRL), KeyActions.DEFINITION),
                "Ctrl+B is Go to Declaration, Alt+F12 is only the Terminal window");
        assertFalse(keymap.matches(KeyEvent.ofKey(KeyCode.F12, KeyModifiers.ALT), KeyActions.DEFINITION));
    }

    @Test
    void oldDigitsNoLongerOpenTheWindowsTheyUsedToOpen() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertFalse(keymap.matches(actionChord('1'), KeyActions.activateToolWindow("run")),
                "Alt+1 is the Project pane in IntelliJ, not Run");
        assertFalse(keymap.matches(actionChord('3'), KeyActions.activateToolWindow("problems")),
                "Alt+3 is not the Problems chord any more, Alt+6 is");
        assertFalse(keymap.matches(actionChord('4'), KeyActions.activateToolWindow("acp.agents")),
                "Alt+4 is Run, not ACP Agents");
        assertFalse(keymap.matches(KeyEvent.ofChar('1'), KeyActions.activateToolWindow("run")),
                "the bare 1 no longer opens Run");
        assertFalse(keymap.matches(KeyEvent.ofChar('3'), KeyActions.activateToolWindow("problems")),
                "the bare 3 no longer opens Problems");
    }

    @Test
    void theIntellijReferenceOfEachWindowComesFromTheComparisonTable() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertEquals("", IntellijReference.helpText(keymap, KeyActions.activateToolWindow("run")),
                "Run is bound to Alt+4 already, so the help does not repeat it");
        assertEquals("", IntellijReference.helpText(keymap, KeyActions.activateToolWindow("problems")),
                "Problems is bound to Alt+6 already, so the help does not repeat it");
        assertEquals("", IntellijReference.helpText(keymap, KeyActions.activateToolWindow("terminal")),
                "Terminal is bound to Alt+F12 already, so the help does not repeat it");
        assertEquals("", IntellijReference.helpText(keymap, KeyActions.activateToolWindow("acp.agents")),
                "ACP Agents has no IntelliJ window, so the help shows no reference");
        assertEquals("", IntellijReference.helpText(keymap, KeyActions.ACTIVATE_PROJECT),
                "Project is bound to Alt+1 already, so the help does not repeat it");
        assertEquals("(IntelliJ: Ctrl+Alt+S)", IntellijReference.helpText(keymap, KeyActions.SHELL_SETTINGS),
                "an unbound action keeps its IntelliJ reference in the help");
        assertEquals("", IntellijReference.paletteHint(keymap, KeyActions.activateToolWindow("run")),
                "Run answers to Alt+4 already, so the palette shows nothing extra");
        assertEquals("(IntelliJ: Alt+F12)", IntellijReference.paletteHint(keymap, KeyActions.activateToolWindow("terminal")),
                "Terminal also answers to Alt+2, so the palette shows the IntelliJ chord");
    }

    @Test
    void bareShortcutsSwitchWhileTheShellHasTheKeyboardAndChordsSurviveCapture() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertTrue(keymap.matches(KeyEvent.ofChar('8'), KeyActions.activateToolWindow("acp.agents")),
                "the declared shortcut switches the tab while no input has focus");
        assertFalse(keymap.matchesReserved(KeyEvent.ofChar('8'), KeyActions.activateToolWindow("acp.agents")),
                "bare printable characters must never survive a capturing window");
        assertTrue(keymap.matchesReserved(actionChord('8'), KeyActions.activateToolWindow("acp.agents")),
                "the alt chord stays reserved and reaches the shell while an input has focus");
        assertTrue(keymap.matchesReserved(keypress('p', KeyModifiers.CTRL), SEARCH_EVERYWHERE),
                "the palette chord stays reserved and reaches the shell while an input has focus");
        assertTrue(keymap.matchesReserved(KeyEvent.ofKey(KeyCode.F1), KEYMAP_HELP),
                "the help chord stays reserved and reaches the shell while an input has focus");
        assertFalse(keymap.matchesReserved(keypress('c', KeyModifiers.CTRL), QUIT),
                "quit is deliberately not reserved: a capturing terminal keeps Ctrl+C for itself");
    }

    @Test
    void switchingTheProfileChangesTheBindingsWithoutCodeChanges() {
        Keymap intellij = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        Keymap vim = Keymap.ofProfile(KeymapProfile.VIM, WINDOWS);

        assertTrue(vim.matches(keypress('k', KeyModifiers.NONE), MOVE_UP),
                "the vim profile must navigate the project list with k");
        assertTrue(vim.matches(keypress('j', KeyModifiers.NONE), MOVE_DOWN),
                "the vim profile must navigate the project list with j");
        assertTrue(intellij.matches(KeyEvent.ofKey(KeyCode.DOWN), MOVE_DOWN),
                "the intellij profile navigates with the arrow keys");
        assertFalse(intellij.matches(keypress('k', KeyModifiers.NONE), MOVE_UP),
                "the intellij profile must not navigate with bare letters");
        assertFalse(vim.matches(KeyEvent.ofKey(KeyCode.DOWN), MOVE_UP),
                "in the vim profile the arrow keys must not drive the project list up");
        assertTrue(vim.matches(KeyEvent.ofChar('c', KeyModifiers.CTRL), QUIT),
                "every profile keeps quit on Ctrl+C only");
        assertFalse(vim.matches(keypress('q', KeyModifiers.NONE), QUIT),
                "no profile keeps bare q as quit; capturing inputs stay safe");
    }

    @Test
    void catalogListsEveryActionWithADescriptionAndTheIntelliJReference() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        Set<String> ids = new LinkedHashSet<>(keymap.actions().stream().map(KeyAction::id).toList());
        // Catalog includes: basic actions, shell actions, and tool window activations
        Set<String> expected = Set.of(QUIT, MOVE_UP, MOVE_DOWN, SEARCH_EVERYWHERE, KEYMAP_HELP,
                "shell_menu",
                "run.debug", "run.execute", "run.refresh", "run.stop", "run.choose-configuration",
                "debug.pause", "debug.resume", "debug.step-into", "debug.step-out", "debug.step-over", "debug.set-value",
                "debug.exception-uncaught", "debug.exception-caught",
                "debug.view-breakpoints", "debug.remove-all-breakpoints",
                "debug.run-to-cursor",
                "debug.smart-step-into",
                "terminal.execute",
                "problems.navigate", "problems.refresh", "problems.select-next", "problems.select-previous",
                "problems.filter-all", "problems.filter-errors", "problems.filter-warnings",
                "problems.expand", "problems.collapse", "problems.toggle-group",
                "editor_open", "editor_save", "editor_undo", "editor_redo", "editor_find",
                "editor_cut", "editor_copy", "editor_paste", "editor_duplicateLine", "editor_selectAll",
                "editor_close", "editor_nextTab", "editor_previousTab", "editor_definition",
                "editor_usages", "editor_nextProblem", "editor_previousProblem", "editor_nextChange", "editor_previousChange", "editor_rollbackChange", "editor_quickFix", "editor_completion",
                "editor_quickDocumentation", "editor_quickDefinition", "editor_generate",
                "editor_extractVariable", "editor_extractMethod", "editor_extractConstant",
                "editor_addToAgentContext",
                "editor_reformatCode", "editor_optimizeImports",
                "editor_rename",
                "editor_toggleImportFold",
                "editor_fold", "editor_unfold", "editor_foldAll", "editor_unfoldAll",
                "editor_toggleBreakpoint", "editor_editBreakpointCondition",
                "navigation_goToFile", "navigation_goToClass", "navigation_goToSymbol", "navigation_fileStructure", "navigation_findInFiles",
                "navigation_goToLine", "navigation_back", "navigation_forward",
                "navigation_recentLocations", "navigation_lastEditLocation", "navigation_typeHierarchy", "navigation_callHierarchy",
                "navigation_focusBreadcrumbs",
                "layout_project_wider", "layout_project_narrower", "layout_bottom_taller", "layout_bottom_shorter",
                "focusEditor", "shell.theme.switch", "shell.settings", "project_new_file", "project_new_directory", "project_rename",
                "project_delete", "project_refresh", "idea-mcp.connect",
                "maven.toggle-skip-tests", "maven.refresh",
                "project_view_menu", "project_new_menu", "project_select_opened_file", "project_expand_all",
                "project_collapse_all", "project_options_menu", "project_show_hidden", "project_hide",
                "ActivateProjectToolWindow", "ActivateRunToolWindow", "ActivateTerminalToolWindow",
                "ActivateProblemsToolWindow", "ActivateAcpAgentsToolWindow",
                "vcs_showDiff", "vcs_refresh", "vcs_diffWorkingTree", "vcs_stage", "vcs_unstage", "vcs_commit",
                "vcs_switchBranch", "diff_nextHunk", "diff_previousHunk", "diff_toggleUnified",
                "editor_extendSelection", "editor_shrinkSelection",
                "editor_toggleBookmark", "editor_toggleBookmarkWithMnemonic", "navigation_showBookmarks");
        assertEquals(expected, ids);
        assertEquals("(IntelliJ: Double Shift, not sent by terminals)", IntellijReference.helpText(keymap, SEARCH_EVERYWHERE));
        assertEquals("", IntellijReference.paletteHint(keymap, SEARCH_EVERYWHERE),
                "a chord a terminal cannot send is never a palette hint");
        assertEquals("", IntellijReference.helpText(keymap, KEYMAP_HELP),
                "F1 has no IntelliJ chord in the comparison table, the help overlay shows none");
        assertEquals("", IntellijReference.helpText(keymap, "ActivateRunToolWindow"),
                "Run is bound to Alt+4 already, so the help does not repeat it");
        for (KeyAction action : keymap.actions()) {
            assertFalse(keymap.describeBindings(action.id()).isBlank(),
                    "every shipped action must bind at least one chord: " + action.id());
        }
    }

    @Test
    void altEnterOffersQuickFixesInBothProfilesAndPlainEnterStillOpensTheFile() {
        Keymap intellij = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        Keymap vim = Keymap.ofProfile(KeymapProfile.VIM, WINDOWS);

        assertTrue(intellij.matches(KeyEvent.ofKey(KeyCode.ENTER, KeyModifiers.ALT), KeyActions.QUICK_FIX));
        assertTrue(vim.matches(KeyEvent.ofKey(KeyCode.ENTER, KeyModifiers.ALT), KeyActions.QUICK_FIX));
        assertFalse(intellij.matches(KeyEvent.ofKey(KeyCode.ENTER), KeyActions.QUICK_FIX));
        assertTrue(intellij.matches(KeyEvent.ofKey(KeyCode.ENTER), KeyActions.OPEN_FILE));
    }

    @Test
    void ctrlHIsTypeHierarchyOnlyWhereTheKeyboardProtocolTellsItApartFromBackspace() {
        Keymap kitty = Keymap.ofProfile(KeymapProfile.DEFAULT, KeyboardMode.AUTO, WINDOWS);
        Keymap legacy = Keymap.ofProfile(KeymapProfile.DEFAULT, KeyboardMode.LEGACY, WINDOWS);
        KeyEvent ctrlH = keypress('h', KeyModifiers.CTRL);
        KeyEvent backspace = KeyEvent.ofKey(KeyCode.BACKSPACE, KeyModifiers.NONE);

        assertTrue(kitty.matches(ctrlH, KeyActions.TYPE_HIERARCHY));
        assertFalse(legacy.matches(ctrlH, KeyActions.TYPE_HIERARCHY),
                "a legacy terminal sends Ctrl+H as Backspace, so the chord must not be bound there");
        assertFalse(kitty.matches(backspace, KeyActions.TYPE_HIERARCHY));
        assertFalse(legacy.matches(backspace, KeyActions.TYPE_HIERARCHY));
    }

    @Test
    void ctrlAltLReformatsAndCtrlAltOOptimizesImportsWithoutTakingCtrlO() {
        Keymap intellij = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        Keymap vim = Keymap.ofProfile(KeymapProfile.VIM, WINDOWS);
        KeyModifiers ctrlAlt = KeyModifiers.of(true, true, false);

        assertTrue(intellij.matches(keypress('l', ctrlAlt), KeyActions.REFORMAT_CODE));
        assertTrue(intellij.matches(keypress('o', ctrlAlt), KeyActions.OPTIMIZE_IMPORTS));
        assertTrue(vim.matches(keypress('l', ctrlAlt), KeyActions.REFORMAT_CODE));
        assertFalse(intellij.matches(keypress('l', ctrlAlt), KeyActions.OPTIMIZE_IMPORTS));
        assertFalse(intellij.matches(keypress('o', KeyModifiers.CTRL), KeyActions.OPTIMIZE_IMPORTS));
        assertTrue(intellij.matches(keypress('o', KeyModifiers.CTRL), KeyActions.GO_TO_FILE));
        assertFalse(intellij.matches(keypress('o', KeyModifiers.of(true, true, true)), KeyActions.OPTIMIZE_IMPORTS),
                "Ctrl+Alt+Shift+O stays unbound");
        assertTrue(intellij.matchesReserved(keypress('l', ctrlAlt), KeyActions.REFORMAT_CODE),
                "the chord still reaches the shell while the editor has focus");
        assertTrue(intellij.matchesReserved(keypress('o', ctrlAlt), KeyActions.OPTIMIZE_IMPORTS));
    }

    @Test
    void userKeymapFileReplacesMentionedActionsAndKeepsTheRest(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, """
                # replace one navigation chord
                moveUp = Ctrl+k
                ActivateRunToolWindow = F6
                """);

        Keymap keymap = Keymap.load(KeymapProfile.VIM, WINDOWS, userFile);

        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F6), KeyActions.activateToolWindow("run")));
        assertFalse(keymap.matches(actionChord('4'), KeyActions.activateToolWindow("run")),
                "a mentioned action must lose the profile triggers");
        assertTrue(keymap.matches(keypress('p', KeyModifiers.CTRL), SEARCH_EVERYWHERE),
                "unmentioned actions keep the profile bindings");
        assertTrue(keymap.matches(keypress('k', KeyModifiers.CTRL), MOVE_UP),
                "the user file replaces the triggers of every mentioned action");
        assertFalse(keymap.matches(keypress('k', KeyModifiers.NONE), MOVE_UP));
        assertEquals("vim + user file", keymap.source());
    }

    @Test
    void userKeymapFileWithoutRelevantEntriesKeepsTheProfileAsIs(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "# nothing bound: comments are not actions\n");

        Keymap keymap = Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile);

        assertTrue(keymap.matches(actionChord('8'), KeyActions.activateToolWindow("acp.agents")));
        assertEquals("intellij + user file", keymap.source());
    }

    @Test
    void userKeymapFileThatDoesNotExistKeepsTheProfileBindings(@TempDir Path tempDir) {
        Keymap keymap = Keymap.load(KeymapProfile.DEFAULT, WINDOWS,
                tempDir.resolve("absent.properties"));

        assertTrue(keymap.matches(actionChord('8'), KeyActions.activateToolWindow("acp.agents")));
        assertEquals("intellij", keymap.source());
    }

    @Test
    void unknownActionNameInUserKeymapFileFailsFastNamingTheFileAndTheLine(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "# an unrelated entry first\n\nmoveDown = Ctrl+p\nActivateRunToolWidnow = F9\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile));

        assertTrue(failure.getMessage().contains("ActivateRunToolWidnow"), failure.getMessage());
        assertTrue(failure.getMessage().contains("(line 4)"), failure.getMessage());
        assertTrue(failure.getMessage().contains(userFile.toString()), failure.getMessage());
    }

    @Test
    void conflictingTriggersInUserKeymapFileFailFast(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "moveDown = Ctrl+p\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile));

        assertTrue(failure.getMessage().contains("'moveDown'"), failure.getMessage());
        assertTrue(failure.getMessage().contains(SEARCH_EVERYWHERE), failure.getMessage());
    }

    @Test
    void bareCharacterOnAReservedActionIsRejected(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "ActivateRunToolWindow = 1\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile));

        assertTrue(failure.getMessage().contains("ActivateRunToolWindow"), failure.getMessage());
    }

    @Test
    void barePrintableOnThePaletteActionIsRejected(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "SearchEverywhere = p\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile));

        assertTrue(failure.getMessage().contains(SEARCH_EVERYWHERE) || failure.getMessage().contains("'p'"),
                failure.getMessage());
    }

    @Test
    void barePrintableCharacterOnQuitIsRejectedNamingTheFileAndTheLine(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "# a comment line\nmoveUp = Ctrl+k\nquit = q\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile));

        assertTrue(failure.getMessage().contains("'quit'"), failure.getMessage());
        assertTrue(failure.getMessage().contains(userFile.toString()), failure.getMessage());
        assertTrue(failure.getMessage().contains("(line 3)"), failure.getMessage());
    }

    @Test
    void chordOnQuitIsStillAccepted(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "quit = Ctrl+e\n");

        Keymap keymap = Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile);

        assertTrue(keymap.matches(keypress('e', KeyModifiers.CTRL), QUIT),
                "a chord on quit stays a legal rebinding, only bare printable characters are rejected");
        assertFalse(keymap.matches(keypress('q', KeyModifiers.NONE), QUIT),
                "the rejected bare q must not have survived as a quit trigger");
    }

    @Test
    void invalidTriggerInUserKeymapFileFailsFastNamingTheFile(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "moveUp = Super+F13\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> Keymap.load(KeymapProfile.DEFAULT, KeyboardMode.LEGACY, WINDOWS, userFile));

        assertTrue(failure.getMessage().contains(userFile.toString()), failure.getMessage());
    }

    @Test
    void triggersTheLegacyProtocolNeverSendsFailFastNamingTheFile(@TempDir Path tempDir) throws Exception {
        List<String> unsent = List.of("moveUp = Hyper+k", "moveUp = Meta+Enter", "moveUp = Keypad_Enter",
                "moveUp = F13", "moveUp = Shift+F35");
        for (int index = 0; index < unsent.size(); index++) {
            Path userFile = Files.createDirectories(tempDir.resolve("case" + index)).resolve("keymap.properties");
            Files.writeString(userFile, unsent.get(index) + "\n");

            IllegalStateException failure = assertThrows(IllegalStateException.class,
                    () -> Keymap.load(KeymapProfile.DEFAULT, KeyboardMode.LEGACY, WINDOWS, userFile));

            assertTrue(failure.getMessage().contains(userFile.toString()), failure.getMessage());
        }
    }

    @Test
    void theLegacyProtocolDeliversTheFunctionKeysUpToF12AndNoModifierBeyondCtrlAltShift() {
        assertTrue(Keymap.deliverableInLegacyProtocol("Ctrl+F12"));
        assertTrue(Keymap.deliverableInLegacyProtocol("Shift+F2"));
        assertTrue(Keymap.deliverableInLegacyProtocol("Ctrl+Alt+k"));
        assertFalse(Keymap.deliverableInLegacyProtocol("F13"));
        assertFalse(Keymap.deliverableInLegacyProtocol("Ctrl+Super+k"));
    }

    @Test
    void theProfilesAnswerNoKeypadAliasAndNoWordWiseChordTheLegacyProtocolCannotTell() {
        for (KeymapProfile profile : KeymapProfile.values()) {
            Keymap keymap = Keymap.ofProfile(profile, KeyboardMode.LEGACY, WINDOWS);

            assertFalse(keymap.bindings().matches(keypress('w', KeyModifiers.CTRL), "deleteWordBackward"),
                    profile.displayName() + ": Ctrl+w must reach text inputs as before, not delete a word");
            assertFalse(keymap.bindings().matches(KeyEvent.ofKey(KeyCode.KP_ENTER), "confirm"),
                    profile.displayName() + ": the keypad Enter alias is a TamboUI 0.7 addition");
            assertTrue(keymap.bindings().matches(KeyEvent.ofKey(KeyCode.ENTER), "confirm"),
                    profile.displayName() + ": Enter still confirms");
        }
    }

    @Test
    void malformedUnicodeEscapeInUserKeymapFileFailsFastNamingTheFileAndTheLine(@TempDir Path tempDir)
            throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "# a comment line\nmoveUp = Ctrl+k\nActivateRunToolWindow = \\uZZZZ\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile));

        assertTrue(failure.getMessage().contains(userFile.toString()), failure.getMessage());
        assertTrue(failure.getMessage().contains("(line 3)"), failure.getMessage());
        assertTrue(failure.getMessage().contains("Malformed"), failure.getMessage());
    }

    @Test
    void malformedUnicodeEscapeAfterAValidOneNamesTheBadLine(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "moveUp = \\u0041\n# a comment line\nActivateRunToolWindow = \\uZZZZ\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile));

        assertTrue(failure.getMessage().contains(userFile.toString()), failure.getMessage());
        assertTrue(failure.getMessage().contains("(line 3)"), failure.getMessage());
    }

    @Test
    void malformedUnicodeEscapeInACommentIsIgnored(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "# a bad escape \\uZZZZ in a comment\nmoveUp = Ctrl+k\n");

        Keymap keymap = Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile);

        assertTrue(keymap.matches(keypress('k', KeyModifiers.CTRL), MOVE_UP),
                "comments are not parsed as bindings, their escapes never reach Properties.load");
    }

    @Test
    void defaultKeymapHonorsTheProfileNameAndTheConfigRoot(@TempDir Path configRoot) throws Exception {
        Files.createDirectories(configRoot.resolve("vintelli"));
        Files.writeString(configRoot.resolve("vintelli/keymap.properties"), "moveUp = Ctrl+k\n");

        Keymap keymap = Keymap.defaultKeymap(WINDOWS, "vim", "auto", configRoot);

        assertEquals("vim + user file", keymap.source());
        assertTrue(keymap.matches(keypress('k', KeyModifiers.CTRL), MOVE_UP));
        assertEquals("intellij",
                Keymap.defaultKeymap(WINDOWS, "intellij", "auto", configRoot.resolve("absent")).source());
        assertThrows(IllegalArgumentException.class,
                () -> Keymap.defaultKeymap(WINDOWS, "emacs", "auto", configRoot));
    }

    @Test
    void configRootFollowsTheDocumentedFallbackOrder() {
        String absolute = System.getProperty("java.io.tmpdir");
        String home = System.getProperty("user.home");

        assertEquals(Path.of(absolute), ConfigDirectory.configRoot(absolute, absolute + "-xdg", absolute + "-app", home));
        assertEquals(Path.of(absolute), ConfigDirectory.configRoot(null, absolute, absolute + "-app", home));
        assertEquals(Path.of(absolute + "-app"), ConfigDirectory.configRoot(null, "relative-xdg", absolute + "-app", home));
        assertEquals(Path.of(home, ".config"), ConfigDirectory.configRoot(null, null, null, home));
        assertNull(ConfigDirectory.configRoot(null, null, null, null));
    }

    @Test
    void userKeymapFileComesFromTheResolvedConfigRoot() {
        String directory = System.getProperty("java.io.tmpdir");
        Properties system = new Properties();
        system.setProperty(ConfigDirectory.USER_KEYMAP_DIR_PROPERTY, directory);

        Path userKeymapFile = ConfigDirectory.userKeymapFile(Map.of(), system);

        assertEquals(Path.of(directory, "vintelli", "keymap.properties"), userKeymapFile);
    }

    @Test
    void intellijChordsRouteTheAlignedActions() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertTrue(keymap.matches(keypress('b', KeyModifiers.CTRL), KeyActions.DEFINITION));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F7, KeyModifiers.ALT), KeyActions.USAGES));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F2), KeyActions.NEXT_PROBLEM));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F4, KeyModifiers.CTRL), KeyActions.CLOSE_TAB));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.RIGHT, KeyModifiers.ALT), KeyActions.NEXT_TAB));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.LEFT, KeyModifiers.ALT), KeyActions.PREVIOUS_TAB));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F1, KeyModifiers.ALT), KeyActions.PROJECT_SELECT_OPENED_FILE));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F6, KeyModifiers.SHIFT), KeyActions.PROJECT_RENAME));
    }

    @Test
    void shiftF6RenamesTheProjectEntryAndTheEditorSymbolInTheIntellijProfile() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertEquals(Set.of(KeyActions.PROJECT_RENAME, KeyActions.EDITOR_RENAME),
                answeringActions(keymap, KeyEvent.ofKey(KeyCode.F6, KeyModifiers.SHIFT)));
    }

    @Test
    void shiftF2GoesToPreviousProblemAndBareF2StaysOnNextProblemInTheIntellijProfile() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F2), KeyActions.NEXT_PROBLEM));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F2, KeyModifiers.SHIFT), KeyActions.PREVIOUS_PROBLEM));
        assertFalse(keymap.matches(KeyEvent.ofKey(KeyCode.F2, KeyModifiers.SHIFT), KeyActions.NEXT_PROBLEM),
                "Shift+F2 must not reach Next Problem");
        assertFalse(keymap.matches(KeyEvent.ofKey(KeyCode.F2), KeyActions.PREVIOUS_PROBLEM),
                "bare F2 must not reach Previous Problem");
        assertEquals(Set.of(KeyActions.NEXT_PROBLEM), answeringActions(keymap, KeyEvent.ofKey(KeyCode.F2)));
        assertEquals(Set.of(KeyActions.PREVIOUS_PROBLEM),
                answeringActions(keymap, KeyEvent.ofKey(KeyCode.F2, KeyModifiers.SHIFT)));
        assertFalse(keymap.matches(KeyEvent.ofKey(KeyCode.F2, KeyModifiers.CTRL), KeyActions.NEXT_PROBLEM),
                "Ctrl+F2 is no chord of Next Problem");
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F6, KeyModifiers.SHIFT), KeyActions.PROJECT_RENAME),
                "Shift+F6 keeps renaming while Shift+F2 belongs to Previous Problem");
    }

    @Test
    void shiftF8GoesToPreviousProblemAndBareF8StaysOnNextProblemInTheVimProfile() {
        Keymap vim = Keymap.ofProfile(KeymapProfile.VIM, WINDOWS);

        assertTrue(vim.matches(KeyEvent.ofKey(KeyCode.F8), KeyActions.NEXT_PROBLEM));
        assertTrue(vim.matches(KeyEvent.ofKey(KeyCode.F8, KeyModifiers.SHIFT), KeyActions.PREVIOUS_PROBLEM));
        assertFalse(vim.matches(KeyEvent.ofKey(KeyCode.F8, KeyModifiers.SHIFT), KeyActions.NEXT_PROBLEM),
                "Shift+F8 must not reach Next Problem");
        assertFalse(vim.matches(KeyEvent.ofKey(KeyCode.F8), KeyActions.PREVIOUS_PROBLEM),
                "bare F8 must not reach Previous Problem");
        assertEquals(Set.of(KeyActions.NEXT_PROBLEM), answeringActions(vim, KeyEvent.ofKey(KeyCode.F8)));
    }

    @Test
    void ctrlGGoesToLineInTheIntellijProfileAndAltGInVim() {
        Keymap intellij = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        Keymap vim = Keymap.ofProfile(KeymapProfile.VIM, WINDOWS);

        assertTrue(intellij.matches(keypress('g', KeyModifiers.CTRL), KeyActions.GO_TO_LINE),
                "Ctrl+G is Go to Line in the intellij profile");
        assertTrue(intellij.matchesReserved(keypress('g', KeyModifiers.CTRL), KeyActions.GO_TO_LINE),
                "Ctrl+G still reaches the shell while an input has focus");
        assertFalse(vim.matches(keypress('g', KeyModifiers.CTRL), KeyActions.GO_TO_LINE),
                "the vim profile does not take Ctrl+G");
        assertTrue(vim.matches(KeyEvent.ofChar('g', KeyModifiers.ALT), KeyActions.GO_TO_LINE),
                "Alt+G is Go to Line in the vim profile, which had no Alt+G");
    }

    @Test
    void intellijProfileNoLongerBindsTheChordsItReplaced() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertNoActionAnswers(keymap, KeyEvent.ofKey(KeyCode.F12), "bare F12 (Go to Definition before the alignment)");
        assertNoActionAnswers(keymap, KeyEvent.ofChar('u', KeyModifiers.ALT), "Alt+U (Find Usages before the alignment)");
        assertEquals(Set.of(KeyActions.EXTEND_SELECTION), answeringActions(keymap, keypress('w', KeyModifiers.CTRL)),
                "Ctrl+W is Extend Selection, no longer Close Tab");
        assertNoActionAnswers(keymap, KeyEvent.ofChar(']', KeyModifiers.ALT), "Alt+] (Next Tab before the alignment)");
        assertNoActionAnswers(keymap, KeyEvent.ofChar('[', KeyModifiers.ALT), "Alt+[ (Previous Tab before the alignment)");
        assertEquals(Set.of(KeyActions.DEBUG_STEP_OVER), answeringActions(keymap, KeyEvent.ofKey(KeyCode.F8)),
                "F8 is no longer Next Problem; it answers only the stepping action");
        assertNoActionAnswers(keymap, KeyEvent.ofKey(KeyCode.F3), "F3 (Select Opened File before the alignment)");
    }

    @Test
    void vimProfileKeepsTheChordsOfTheAlignedActions() {
        Keymap vim = Keymap.ofProfile(KeymapProfile.VIM, WINDOWS);

        assertTrue(vim.matches(KeyEvent.ofKey(KeyCode.F12), KeyActions.DEFINITION));
        assertTrue(vim.matches(KeyEvent.ofChar('u', KeyModifiers.ALT), KeyActions.USAGES));
        assertTrue(vim.matches(KeyEvent.ofKey(KeyCode.F8), KeyActions.NEXT_PROBLEM));
        assertTrue(vim.matches(keypress('w', KeyModifiers.CTRL), KeyActions.CLOSE_TAB));
        assertTrue(vim.matches(KeyEvent.ofChar(']', KeyModifiers.ALT), KeyActions.NEXT_TAB));
        assertTrue(vim.matches(KeyEvent.ofChar('[', KeyModifiers.ALT), KeyActions.PREVIOUS_TAB));
        assertTrue(vim.matches(KeyEvent.ofKey(KeyCode.F3), KeyActions.PROJECT_SELECT_OPENED_FILE));
        assertTrue(vim.matches(keypress('b', KeyModifiers.CTRL), KeyActions.TOGGLE_BREAKPOINT));
        assertTrue(vim.matches(KeyEvent.ofKey(KeyCode.F2), KeyActions.PROJECT_RENAME));
        assertFalse(vim.matches(keypress('b', KeyModifiers.CTRL), KeyActions.DEFINITION),
                "the aligned chords stay out of the vim profile");
        assertFalse(vim.matches(KeyEvent.ofKey(KeyCode.F6, KeyModifiers.SHIFT), KeyActions.PROJECT_RENAME));
    }

    @Test
    void ctrlDDuplicatesTheLineOnlyInTheIntellijProfile() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertTrue(keymap.matches(keypress('d', KeyModifiers.CTRL), KeyActions.DUPLICATE_LINE));
        assertTrue(keymap.matchesReserved(keypress('d', KeyModifiers.CTRL), KeyActions.DUPLICATE_LINE),
                "Ctrl+D keeps reaching the shell while the editor captures the keyboard");
        Set<String> answering = new LinkedHashSet<>();
        for (KeyAction action : keymap.actions()) {
            if (keymap.matches(keypress('d', KeyModifiers.CTRL), action.id())) {
                answering.add(action.id());
            }
        }
        assertEquals(Set.of(KeyActions.DUPLICATE_LINE), answering, "no other action answers Ctrl+D");
    }

    @Test
    void vimProfileBindsNothingToDuplicateLine() {
        Keymap vim = Keymap.ofProfile(KeymapProfile.VIM, WINDOWS);

        assertFalse(vim.isBound(KeyActions.DUPLICATE_LINE));
        assertFalse(vim.matches(keypress('d', KeyModifiers.CTRL), KeyActions.DUPLICATE_LINE));
    }

    @Test
    void ctrlASelectsAllInTheIntellijProfileAndStaysOutOfTheCapturedInput() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertTrue(keymap.matches(keypress('a', KeyModifiers.CTRL), "editor_selectAll"));
        assertFalse(keymap.matchesReserved(keypress('a', KeyModifiers.CTRL), "editor_selectAll"),
                "a capturing terminal keeps Ctrl+A for its own line editing");
        Set<String> answering = new LinkedHashSet<>();
        for (KeyAction action : keymap.actions()) {
            if (keymap.matches(keypress('a', KeyModifiers.CTRL), action.id())) {
                answering.add(action.id());
            }
        }
        assertEquals(Set.of("editor_selectAll"), answering, "no other action answers Ctrl+A");
    }

    @Test
    void ctrlNGoesToClassButStaysWithACapturingWindow() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertTrue(keymap.matches(keypress('n', KeyModifiers.CTRL), KeyActions.GO_TO_CLASS));
        assertFalse(keymap.matchesReserved(keypress('n', KeyModifiers.CTRL), KeyActions.GO_TO_CLASS),
                "a capturing terminal keeps Ctrl+N for its history and the ACP chat for a new conversation");
    }

    @Test
    void vimProfileSelectsAllOnCtrlEBecauseCtrlAIsVimIncrement() {
        Keymap vim = Keymap.ofProfile(KeymapProfile.VIM, WINDOWS);

        assertTrue(vim.matches(keypress('e', KeyModifiers.CTRL), "editor_selectAll"));
        assertFalse(vim.matches(keypress('a', KeyModifiers.CTRL), "editor_selectAll"));
    }

    @Test
    void ctrlAltVMAndCExtractInTheIntellijProfileAndReachTheShellWhileCaptured() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertTrue(keymap.matches(keypress('v', CTRL_ALT), KeyActions.EXTRACT_VARIABLE));
        assertTrue(keymap.matches(keypress('m', CTRL_ALT), KeyActions.EXTRACT_METHOD));
        assertTrue(keymap.matches(keypress('c', CTRL_ALT), KeyActions.EXTRACT_CONSTANT));
        assertTrue(keymap.matchesReserved(keypress('v', CTRL_ALT), KeyActions.EXTRACT_VARIABLE),
                "the extract chords keep reaching the shell while the editor captures the keyboard");
    }

    @Test
    void eachExtractChordAnswersOnlyItsOwnActionInTheIntellijProfile() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertEquals(Set.of(KeyActions.EXTRACT_VARIABLE), answeringActions(keymap, keypress('v', CTRL_ALT)));
        assertEquals(Set.of(KeyActions.EXTRACT_METHOD), answeringActions(keymap, keypress('m', CTRL_ALT)));
        assertEquals(Set.of(KeyActions.EXTRACT_CONSTANT), answeringActions(keymap, keypress('c', CTRL_ALT)),
                "Alt+C stays Collapse All, which needs no Ctrl");
    }

    @Test
    void ctrlAltAAddsTheEditorContextAndSurvivesACapturingWindow() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertEquals(Set.of(KeyActions.ADD_TO_AGENT_CONTEXT), answeringActions(keymap, keypress('a', CTRL_ALT)));
        assertFalse(keymap.matches(keypress('a', KeyModifiers.CTRL), KeyActions.ADD_TO_AGENT_CONTEXT),
                "Ctrl+A stays Select All");
        assertTrue(keymap.matchesReserved(keypress('a', CTRL_ALT), KeyActions.ADD_TO_AGENT_CONTEXT),
                "the chord still reaches the shell while the ACP prompt captures the keyboard");
    }

    @Test
    void vimProfileBindsNoExtractChord() {
        Keymap vim = Keymap.ofProfile(KeymapProfile.VIM, WINDOWS);

        assertFalse(vim.isBound(KeyActions.EXTRACT_VARIABLE));
        assertFalse(vim.isBound(KeyActions.EXTRACT_METHOD));
        assertFalse(vim.isBound(KeyActions.EXTRACT_CONSTANT));
        assertFalse(vim.matches(keypress('v', CTRL_ALT), KeyActions.EXTRACT_VARIABLE));
    }

    private static void assertNoActionAnswers(Keymap keymap, KeyEvent event, String description) {
        for (KeyAction action : keymap.actions()) {
            assertFalse(keymap.matches(event, action.id()),
                    description + " must not reach " + action.id() + " in the intellij profile");
        }
    }

    private static Set<String> answeringActions(Keymap keymap, KeyEvent event) {
        Set<String> answering = new LinkedHashSet<>();
        for (KeyAction action : keymap.actions()) {
            if (keymap.matches(event, action.id())) {
                answering.add(action.id());
            }
        }
        return answering;
    }

    @Test
    void aKeypadNavigationKeyAnswersToTheActionOfItsMainKey() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.KP_ENTER), KeyActions.OPEN_FILE),
                "keypad Enter opens the selected file like Enter");
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.KP_DELETE), KeyActions.PROJECT_DELETE),
                "keypad Delete deletes the project entry like Delete");
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.KP_ENTER, KeyModifiers.ALT), KeyActions.QUICK_FIX),
                "Alt+keypad Enter asks for the quick fix like Alt+Enter");
        assertTrue(keymap.matchesReserved(KeyEvent.ofKey(KeyCode.KP_HOME, KeyModifiers.ALT), KeyActions.FOCUS_NAVIGATION_BAR),
                "Alt+keypad Home survives a capturing window like Alt+Home");
        assertFalse(keymap.matches(KeyEvent.ofKey(KeyCode.KP_ENTER), KeyActions.PROJECT_DELETE),
                "keypad Enter does not take the Delete action");
        assertFalse(keymap.matches(KeyEvent.ofKey(KeyCode.KP_DELETE), KeyActions.OPEN_FILE),
                "keypad Delete does not take the Enter action");
    }


    @Test
    void keymapReportsTheKeyboardModeItWasBuiltForAndItsProtocol() {
        Keymap auto = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        Keymap legacy = Keymap.ofProfile(KeymapProfile.DEFAULT, KeyboardMode.LEGACY, WINDOWS);

        assertEquals(KeyboardMode.AUTO, auto.keyboardMode());
        assertEquals(KeyboardProtocol.AUTO, auto.keyboardProtocol());
        assertEquals(KeyboardMode.LEGACY, legacy.keyboardMode());
        assertEquals(KeyboardProtocol.LEGACY, legacy.keyboardProtocol());
    }

    @Test
    void theKeyboardModeOfTheDefaultKeymapFailsFastOnAnUnknownValue(@TempDir Path configRoot) {
        assertEquals(KeyboardMode.LEGACY,
                Keymap.defaultKeymap(WINDOWS, "intellij", "Legacy", configRoot).keyboardMode());
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> Keymap.defaultKeymap(WINDOWS, "intellij", "full", configRoot));

        assertTrue(failure.getMessage().contains("auto, legacy"), failure.getMessage());
    }

    @Test
    void ctrlShiftLettersAnswerTheirOwnActionsInTheKittyMode() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, KeyboardMode.AUTO, WINDOWS);

        assertEquals(Set.of(KeyActions.GO_TO_FILE), answeringActions(keymap, ctrlShift('n')),
                "Ctrl+Shift+N is Go to File");
        assertEquals(Set.of(KeyActions.FIND_IN_FILES), answeringActions(keymap, ctrlShift('f')),
                "Ctrl+Shift+F is Find in Files, not Find");
        assertEquals(Set.of(KeyActions.REDO), answeringActions(keymap, ctrlShift('z')),
                "Ctrl+Shift+Z is Redo, not Undo");
        assertEquals(Set.of(KeyActions.GO_TO_FILE), answeringActions(keymap, keypress('o', KeyModifiers.CTRL)),
                "Ctrl+O keeps Go to File as its fallback");
        assertEquals(Set.of(KeyActions.FIND), answeringActions(keymap, keypress('f', KeyModifiers.CTRL)),
                "plain Ctrl+F still runs Find");
        assertEquals(Set.of(KeyActions.UNDO), answeringActions(keymap, keypress('z', KeyModifiers.CTRL)),
                "plain Ctrl+Z still runs Undo");
        assertEquals(Set.of(KeyActions.REDO), answeringActions(keymap, keypress('y', KeyModifiers.CTRL)),
                "Ctrl+Y keeps Redo as its fallback");
    }

    @Test
    void ctrlShiftKeypadPlusAndMinusExpandAndCollapseTheProjectTree() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, KeyboardMode.AUTO, WINDOWS);

        assertEquals(Set.of(KeyActions.PROJECT_EXPAND_ALL, KeyActions.UNFOLD_ALL),
                answeringActions(keymap, KeyEvent.ofKey(KeyCode.KP_ADD, CTRL_SHIFT)),
                "Ctrl+Shift+KP_ADD expands all");
        assertEquals(Set.of(KeyActions.PROJECT_COLLAPSE_ALL, KeyActions.FOLD_ALL),
                answeringActions(keymap, KeyEvent.ofKey(KeyCode.KP_SUBTRACT, CTRL_SHIFT)),
                "Ctrl+Shift+KP_SUBTRACT collapses all");
        assertEquals(Set.of(KeyActions.PROJECT_EXPAND_ALL), answeringActions(keymap, KeyEvent.ofKey(KeyCode.F4)),
                "F4 keeps Expand All as its fallback");
    }

    @Test
    void theLegacyKeymapHasNoCtrlShiftChordAndAnswersThePlainBytesAsBefore() {
        Keymap legacy = Keymap.ofProfile(KeymapProfile.DEFAULT, KeyboardMode.LEGACY, WINDOWS);

        assertEquals(Set.of(KeyActions.GO_TO_CLASS), answeringActions(legacy, keypress('n', KeyModifiers.CTRL)),
                "plain Ctrl+N is Go to Class in the legacy protocol, which cannot tell Ctrl+Shift+N apart");
        assertEquals(Set.of(), answeringActions(legacy, KeyEvent.ofKey(KeyCode.KP_ADD, CTRL_SHIFT)),
                "Ctrl+Shift+KP_ADD is no chord in the legacy protocol");
        assertEquals(Set.of(KeyActions.FIND), answeringActions(legacy, keypress('f', KeyModifiers.CTRL)));
        assertEquals(Set.of(KeyActions.UNDO), answeringActions(legacy, keypress('z', KeyModifiers.CTRL)));
    }

    @Test
    void theKittyModeBindsTheWordWiseChordsAndNeverCtrlW() {
        for (KeymapProfile profile : KeymapProfile.values()) {
            Bindings bindings = Keymap.ofProfile(profile, KeyboardMode.AUTO, WINDOWS).bindings();

            assertTrue(bindings.matches(KeyEvent.ofKey(KeyCode.LEFT, KeyModifiers.CTRL), Actions.MOVE_WORD_LEFT),
                    profile.displayName() + ": Ctrl+Left moves by word");
            assertTrue(bindings.matches(KeyEvent.ofKey(KeyCode.RIGHT, KeyModifiers.CTRL), Actions.MOVE_WORD_RIGHT),
                    profile.displayName() + ": Ctrl+Right moves by word");
            assertTrue(bindings.matches(KeyEvent.ofKey(KeyCode.BACKSPACE, KeyModifiers.CTRL),
                    Actions.DELETE_WORD_BACKWARD), profile.displayName() + ": Ctrl+Backspace deletes a word");
            assertTrue(bindings.matches(KeyEvent.ofKey(KeyCode.DELETE, KeyModifiers.CTRL),
                    Actions.DELETE_WORD_FORWARD), profile.displayName() + ": Ctrl+Delete deletes a word");
            assertFalse(bindings.matches(keypress('w', KeyModifiers.CTRL), Actions.DELETE_WORD_BACKWARD),
                    profile.displayName() + ": Ctrl+w is never a word delete in the Kitty mode");
        }
    }

    @Test
    void theLegacyKeymapHasNoWordWiseChord() {
        Bindings legacy = Keymap.ofProfile(KeymapProfile.DEFAULT, KeyboardMode.LEGACY, WINDOWS).bindings();

        assertFalse(legacy.matches(KeyEvent.ofKey(KeyCode.LEFT, KeyModifiers.CTRL), Actions.MOVE_WORD_LEFT));
        assertFalse(legacy.matches(KeyEvent.ofKey(KeyCode.BACKSPACE, KeyModifiers.CTRL),
                Actions.DELETE_WORD_BACKWARD));
    }

    @Test
    void theKittyModeKeepsTheKeypadAliasesOfThePresets() {
        Bindings kitty = Keymap.ofProfile(KeymapProfile.DEFAULT, KeyboardMode.AUTO, WINDOWS).bindings();

        assertTrue(kitty.matches(KeyEvent.ofKey(KeyCode.KP_ENTER), "confirm"),
                "keypad Enter confirms in the Kitty mode, as it does in the TamboUI presets");
        assertTrue(kitty.matches(KeyEvent.ofKey(KeyCode.KP_DOWN), MOVE_DOWN),
                "the keypad arrow moves down through its preset alias");
    }

    @Test
    void theShortcutTextHidesTheKeypadTwinsUnlessTheActionHasNothingElse(@TempDir Path tempDir) throws Exception {
        Keymap kitty = Keymap.ofProfile(KeymapProfile.DEFAULT, KeyboardMode.AUTO, WINDOWS);
        assertEquals("Down", kitty.describeBindings(MOVE_DOWN),
                "the help, the palette and the inspect surface name Down, not its keypad twin");

        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "navigation_goToLine = Keypad_Home\n");
        Keymap keypadOnly = Keymap.load(KeymapProfile.DEFAULT, KeyboardMode.AUTO, WINDOWS, userFile);
        assertEquals("KP_HOME", keypadOnly.describeBindings(KeyActions.GO_TO_LINE),
                "an action bound to a keypad key only still shows that key");
    }

    @Test
    void theKittyModeAcceptsKeypadKeysAndSuperChordsInTheUserFile(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "navigation_goToLine = Keypad_Home\nnavigation_findInFiles = Super+k\n");

        Keymap keymap = Keymap.load(KeymapProfile.DEFAULT, KeyboardMode.AUTO, WINDOWS, userFile);

        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.KP_HOME), KeyActions.GO_TO_LINE),
                "the keypad Home binding of the user file answers in the Kitty mode");
        assertTrue(keymap.matches(KeyEvent.ofChar('k', KeyModifiers.SUPER), KeyActions.FIND_IN_FILES),
                "the Super chord of the user file answers in the Kitty mode");
    }

    @Test
    void theLegacyKeymapRejectsKeypadKeysInTheUserFile(@TempDir Path tempDir) throws Exception {
        Path userFile = tempDir.resolve("keymap.properties");
        Files.writeString(userFile, "navigation_goToLine = Keypad_Home\n");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> Keymap.load(KeymapProfile.DEFAULT, KeyboardMode.LEGACY, WINDOWS, userFile));

        assertTrue(failure.getMessage().contains("Keypad_Home"), failure.getMessage());
        assertTrue(failure.getMessage().contains(userFile.toString()), failure.getMessage());
    }

    @Test
    void theArrowsPaletteHintStaysEmptyWhileTheKeypadTwinIsBound() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, KeyboardMode.AUTO, WINDOWS);

        assertEquals("", IntellijReference.paletteHint(keymap, MOVE_UP),
                "Move Selection Up answers to the IntelliJ Up chord, the keypad twin is no reason for a hint");
    }

    @Test
    void theStepChordsTakeF7AndF9FromTheProjectActionsOnlyWhileASessionIsSuspended() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        KeyContext suspended = new KeyContext(true);
        KeyEvent f7 = KeyEvent.ofKey(KeyCode.F7);
        KeyEvent f9 = KeyEvent.ofKey(KeyCode.F9);

        assertTrue(keymap.matches(f7, KeyActions.PROJECT_NEW_FILE, KeyContext.NONE));
        assertFalse(keymap.matches(f7, KeyActions.DEBUG_STEP_INTO, KeyContext.NONE),
                "F7 does not step without a suspended session");
        assertTrue(keymap.matches(f9, KeyActions.PROJECT_NEW_DIRECTORY, KeyContext.NONE));
        assertFalse(keymap.matches(f9, KeyActions.DEBUG_RESUME, KeyContext.NONE));

        assertTrue(keymap.matches(f7, KeyActions.DEBUG_STEP_INTO, suspended));
        assertFalse(keymap.matches(f7, KeyActions.PROJECT_NEW_FILE, suspended),
                "F7 gives way to Step Into while a session is suspended");
        assertTrue(keymap.matches(f9, KeyActions.DEBUG_RESUME, suspended));
        assertFalse(keymap.matches(f9, KeyActions.PROJECT_NEW_DIRECTORY, suspended));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F8), KeyActions.DEBUG_STEP_OVER, suspended));
        assertTrue(keymap.matches(KeyEvent.ofKey(KeyCode.F8, KeyModifiers.SHIFT), KeyActions.DEBUG_STEP_OUT, suspended));
        assertFalse(keymap.matches(KeyEvent.ofKey(KeyCode.F8, KeyModifiers.SHIFT), KeyActions.DEBUG_STEP_OVER, suspended),
                "Shift+F8 is Step Out, never Step Over");
        assertTrue(keymap.matchesReserved(KeyEvent.ofKey(KeyCode.F8), KeyActions.DEBUG_STEP_OVER, suspended));
    }

    @Test
    void shiftF9StartsDebugAndLeavesF9ToResumeAndNewDirectory() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        KeyEvent shiftF9 = KeyEvent.ofKey(KeyCode.F9, KeyModifiers.SHIFT);

        assertEquals(Set.of(KeyActions.RUN_DEBUG), answeringActions(keymap, shiftF9),
                "Shift+F9 answers only Debug, not New Directory nor Resume");
        assertTrue(keymap.matches(shiftF9, KeyActions.RUN_DEBUG, new KeyContext(true)));
    }

    @Test
    void altF9RunsToCursorOnlyWhileASessionIsSuspended() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        KeyEvent altF9 = KeyEvent.ofKey(KeyCode.F9, KeyModifiers.ALT);

        assertEquals(Set.of(KeyActions.DEBUG_RUN_TO_CURSOR), answeringActions(keymap, altF9),
                "Alt+F9 answers only Run to Cursor, never Resume");
        assertTrue(keymap.matches(altF9, KeyActions.DEBUG_RUN_TO_CURSOR, new KeyContext(true)));
        assertFalse(keymap.matches(altF9, KeyActions.DEBUG_RUN_TO_CURSOR, KeyContext.NONE),
                "Alt+F9 stays silent without a suspended session");
    }

    @Test
    void theVimProfileKeepsItsF8AndNeverStepsFromTheKeyboard() {
        Keymap vim = Keymap.ofProfile(KeymapProfile.VIM, WINDOWS);
        KeyContext suspended = new KeyContext(true);

        assertTrue(vim.matches(KeyEvent.ofKey(KeyCode.F8), KeyActions.NEXT_PROBLEM, suspended));
        assertFalse(vim.matches(KeyEvent.ofKey(KeyCode.F8), KeyActions.DEBUG_STEP_OVER, suspended));
        assertTrue(vim.matches(KeyEvent.ofKey(KeyCode.F7), KeyActions.PROJECT_NEW_FILE, suspended));
    }

    private static KeyEvent ctrlShift(char lower) {
        return KeyEvent.builder()
                .code(KeyCode.CHAR)
                .modifiers(CTRL_SHIFT)
                .character(Character.toUpperCase(lower))
                .keyCodePoint(lower)
                .shiftedKeyCodePoint(Character.toUpperCase(lower))
                .baseLayoutKeyCodePoint(lower)
                .build();
    }

    private static KeyEvent actionChord(char shortcut) {
        return KeyEvent.ofChar(shortcut, KeyModifiers.ALT);
    }

    private static KeyEvent keypress(char key, KeyModifiers modifiers) {
        return KeyEvent.ofChar(key, modifiers);
    }
}
