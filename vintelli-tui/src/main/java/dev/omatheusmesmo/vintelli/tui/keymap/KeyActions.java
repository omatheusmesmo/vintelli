package dev.omatheusmesmo.vintelli.tui.keymap;

import dev.omatheusmesmo.vintelli.tui.ToolWindow;
import dev.tamboui.tui.bindings.Actions;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Action ids the TUI shell answers to. Shell navigation reuses the TamboUI
 * standard action names ({@code moveUp}, {@code moveDown}, {@code quit}); the
 * IntelliJ-like features use the IntelliJ action ids ({@code SearchEverywhere}
 * stands in for the Double Shift chord, {@code Activate<Name>ToolWindow} for
 * the {@code Alt+<n>} tool window switching), and {@code KeymapHelp} is the
 * Vintelli-specific id for the help overlay.
 */
public final class KeyActions {

    public static final String QUIT = Actions.QUIT;
    public static final String MOVE_UP = Actions.MOVE_UP;
    public static final String MOVE_DOWN = Actions.MOVE_DOWN;
    public static final String SEARCH_EVERYWHERE = "SearchEverywhere";
    public static final String KEYMAP_HELP = "KeymapHelp";
    public static final String MENU = "shell_menu";
    public static final String OPEN_FILE = "editor_open";
    public static final String SAVE = "editor_save";
    public static final String UNDO = "editor_undo";
    public static final String REDO = "editor_redo";
    public static final String FIND = "editor_find";
    public static final String CUT = "editor_cut";
    public static final String COPY = "editor_copy";
    public static final String PASTE = "editor_paste";
    private static final Set<String> CLIPBOARD_ACTIONS = Set.of(CUT, COPY, PASTE);
    public static final String CLOSE_TAB = "editor_close";
    public static final String NEXT_TAB = "editor_nextTab";
    public static final String PREVIOUS_TAB = "editor_previousTab";
    public static final String DEFINITION = "editor_definition";
    public static final String USAGES = "editor_usages";
    public static final String CALL_HIERARCHY = "navigation_callHierarchy";
    public static final String NEXT_PROBLEM = "editor_nextProblem";
    public static final String PREVIOUS_PROBLEM = "editor_previousProblem";
    public static final String VCS_NEXT_CHANGE = "editor_nextChange";
    public static final String VCS_PREVIOUS_CHANGE = "editor_previousChange";
    public static final String VCS_ROLLBACK_CHANGE = "editor_rollbackChange";
    public static final String QUICK_FIX = "editor_quickFix";
    public static final String COMPLETION = "editor_completion";
    public static final String QUICK_DOCUMENTATION = "editor_quickDocumentation";
    public static final String QUICK_DEFINITION = "editor_quickDefinition";
    public static final String GENERATE = "editor_generate";
    public static final String EXTRACT_VARIABLE = "editor_extractVariable";
    public static final String EXTRACT_METHOD = "editor_extractMethod";
    public static final String EXTRACT_CONSTANT = "editor_extractConstant";
    public static final String REFORMAT_CODE = "editor_reformatCode";
    public static final String OPTIMIZE_IMPORTS = "editor_optimizeImports";
    public static final String EDITOR_RENAME = "editor_rename";
    public static final String TOGGLE_IMPORT_FOLD = "editor_toggleImportFold";
    public static final String FOLD = "editor_fold";
    public static final String UNFOLD = "editor_unfold";
    public static final String FOLD_ALL = "editor_foldAll";
    public static final String UNFOLD_ALL = "editor_unfoldAll";
    public static final String TOGGLE_BREAKPOINT = "editor_toggleBreakpoint";
    public static final String EDIT_BREAKPOINT_CONDITION = "editor_editBreakpointCondition";
    public static final String DUPLICATE_LINE = "editor_duplicateLine";
    public static final String SELECT_ALL = "editor_selectAll";
    public static final String ADD_TO_AGENT_CONTEXT = "editor_addToAgentContext";
    public static final String GO_TO_FILE = "navigation_goToFile";
    public static final String GO_TO_CLASS = "navigation_goToClass";
    public static final String GO_TO_SYMBOL = "navigation_goToSymbol";
    public static final String FILE_STRUCTURE = "navigation_fileStructure";
    public static final String GO_TO_LINE = "navigation_goToLine";
    public static final String FOCUS_NAVIGATION_BAR = "navigation_focusBreadcrumbs";
    public static final String FIND_IN_FILES = "navigation_findInFiles";
    public static final String NAVIGATION_BACK = "navigation_back";
    public static final String NAVIGATION_FORWARD = "navigation_forward";
    public static final String RECENT_LOCATIONS = "navigation_recentLocations";
    public static final String LAST_EDIT_LOCATION = "navigation_lastEditLocation";
    public static final String TYPE_HIERARCHY = "navigation_typeHierarchy";
    public static final String PROJECT_WIDER = "layout_project_wider";
    public static final String PROJECT_NARROWER = "layout_project_narrower";
    public static final String BOTTOM_TALLER = "layout_bottom_taller";
    public static final String BOTTOM_SHORTER = "layout_bottom_shorter";
    public static final String FOCUS_EDITOR = "focusEditor";
    public static final String SWITCH_THEME = "shell.theme.switch";
    public static final String THEME_SWITCH = SWITCH_THEME;
    public static final String SWITCH_SHELL_THEME = SWITCH_THEME;
    public static final String SHELL_THEME_SWITCH = SWITCH_THEME;
    public static final String SHELL_SETTINGS = "shell.settings";
    public static final String PROJECT_NEW_FILE = "project_new_file";
    public static final String PROJECT_NEW_DIRECTORY = "project_new_directory";
    public static final String PROJECT_RENAME = "project_rename";
    public static final String PROJECT_DELETE = "project_delete";
    public static final String PROJECT_REFRESH = "project_refresh";
    public static final String PROJECT_VIEW_MENU = "project_view_menu";
    public static final String PROJECT_VIEW_PROJECT = "project_view_project";
    public static final String PROJECT_NEW_MENU = "project_new_menu";
    public static final String PROJECT_SELECT_OPENED_FILE = "project_select_opened_file";
    public static final String PROJECT_EXPAND_ALL = "project_expand_all";
    public static final String PROJECT_COLLAPSE_ALL = "project_collapse_all";
    public static final String PROJECT_OPTIONS_MENU = "project_options_menu";
    public static final String PROJECT_SHOW_HIDDEN = "project_show_hidden";
    public static final String PROJECT_HIDE = "project_hide";
    public static final String ACTIVATE_PROJECT = "ActivateProjectToolWindow";
        public static final String TOGGLE_TOOL_WINDOW = "ToggleToolWindow";
    public static final String VCS_REFRESH = "vcs_refresh";
    public static final String VCS_SHOW_DIFF = "vcs_showDiff";
    public static final String VCS_DIFF_WORKING_TREE = "vcs_diffWorkingTree";
    public static final String VCS_STAGE = "vcs_stage";
    public static final String VCS_UNSTAGE = "vcs_unstage";
    public static final String VCS_COMMIT = "vcs_commit";
    public static final String VCS_SWITCH_BRANCH = "vcs_switchBranch";
    public static final String IDEA_MCP_CONNECT = "idea-mcp.connect";
    public static final String RUN_DEBUG = "run.debug";
    public static final String RUN_EXECUTE = "run.execute";
    public static final String RUN_STOP = "run.stop";
    public static final String DEBUG_RESUME = "debug.resume";
    public static final String DEBUG_PAUSE = "debug.pause";
    public static final String DEBUG_STEP_OVER = "debug.step-over";
    public static final String DEBUG_STEP_INTO = "debug.step-into";
    public static final String DEBUG_STEP_OUT = "debug.step-out";
    public static final String DEBUG_SET_VALUE = "debug.set-value";
    public static final String DEBUG_EXCEPTION_UNCAUGHT = "debug.exception-uncaught";
    public static final String DEBUG_EXCEPTION_CAUGHT = "debug.exception-caught";
    public static final String DEBUG_VIEW_BREAKPOINTS = "debug.view-breakpoints";
    public static final String DEBUG_REMOVE_ALL_BREAKPOINTS = "debug.remove-all-breakpoints";
    public static final String DEBUG_RUN_TO_CURSOR = "debug.run-to-cursor";
    public static final String DEBUG_SMART_STEP_INTO = "debug.smart-step-into";
    public static final String RUN_REFRESH = "run.refresh";
    public static final String RUN_CHOOSE_CONFIGURATION = "run.choose-configuration";
    public static final String RUN_SELECT_NEXT = "run.select-next";
    public static final String RUN_SELECT_PREVIOUS = "run.select-previous";
    public static final String MAVEN_ACTIVATE = "maven.activate";
    public static final String MAVEN_SELECT_NEXT = "maven.select-next";
    public static final String MAVEN_SELECT_PREVIOUS = "maven.select-previous";
    public static final String MAVEN_EXPAND = "maven.expand";
    public static final String MAVEN_COLLAPSE = "maven.collapse";
    public static final String MAVEN_TOGGLE_SKIP_TESTS = "maven.toggle-skip-tests";
    public static final String MAVEN_REFRESH = "maven.refresh";
    public static final String TERMINAL_EXECUTE = "terminal.execute";
    public static final String ACP_CHAT_NEW = "acp.chat.new";
    public static final String ACP_CHAT_SEND = "acp.chat.send";
    public static final String ACP_CHAT_CANCEL = "acp.chat.cancel";
    public static final String ACP_CHAT_PERMISSION = "acp.chat.permission";
    public static final String ACP_CHAT_CLOSE = "acp.chat.close";
    public static final String ACP_CHAT_SELECT_TAB = "acp.chat.select-tab";
    public static final String ACP_CHAT_HISTORY = "acp.chat.history";
    public static final String PROBLEMS_NAVIGATE = "problems.navigate";
    public static final String PROBLEMS_REFRESH = "problems.refresh";
    public static final String PROBLEMS_SELECT_NEXT = "problems.select-next";
    public static final String PROBLEMS_SELECT_PREVIOUS = "problems.select-previous";
    public static final String PROBLEMS_FILTER_ALL = "problems.filter-all";
    public static final String PROBLEMS_FILTER_ERRORS = "problems.filter-errors";
    public static final String PROBLEMS_FILTER_WARNINGS = "problems.filter-warnings";
    public static final String PROBLEMS_EXPAND = "problems.expand";
    public static final String PROBLEMS_COLLAPSE = "problems.collapse";
    public static final String PROBLEMS_TOGGLE = "problems.toggle-group";
    public static final String DIFF_NEXT_HUNK = "diff_nextHunk";
    public static final String DIFF_PREVIOUS_HUNK = "diff_previousHunk";
    public static final String DIFF_TOGGLE_UNIFIED = "diff_toggleUnified";
    public static final String EXTEND_SELECTION = "editor_extendSelection";
    public static final String SHRINK_SELECTION = "editor_shrinkSelection";
    public static final String TOGGLE_BOOKMARK = "editor_toggleBookmark";
    public static final String TOGGLE_BOOKMARK_WITH_MNEMONIC = "editor_toggleBookmarkWithMnemonic";
    public static final String SHOW_BOOKMARKS = "navigation_showBookmarks";

    /** Stepping actions that act only while a debug session is suspended, see {@link KeyContext}. */
    public static final Set<String> DEBUG_SESSION_ACTIONS = Set.of(DEBUG_RESUME, DEBUG_STEP_OVER, DEBUG_STEP_INTO,
            DEBUG_STEP_OUT, DEBUG_RUN_TO_CURSOR, DEBUG_SMART_STEP_INTO);

    /** Actions on the debugger chords, which a window that claims the keyboard keeps for itself. */
    public static final Set<String> DEBUGGER_KEY_ACTIONS = Set.of(DEBUG_RESUME, DEBUG_STEP_OVER, DEBUG_STEP_INTO,
            DEBUG_STEP_OUT, RUN_DEBUG, DEBUG_RUN_TO_CURSOR, DEBUG_SMART_STEP_INTO);

    public static List<KeyAction> shellActions() {
        return List.of(new KeyAction(MENU, "Open Menu"),
                new KeyAction(OPEN_FILE, "Open Selected File"),
                new KeyAction(SAVE, "Save File"), new KeyAction(UNDO, "Undo"),
                new KeyAction(REDO, "Redo"), new KeyAction(FIND, "Find in Editor"),
                new KeyAction(CUT, "Cut"), new KeyAction(COPY, "Copy"),
                new KeyAction(PASTE, "Paste"),
                new KeyAction(DUPLICATE_LINE, "Duplicate Line"),
                new KeyAction(SELECT_ALL, "Select All"),
                new KeyAction(CLOSE_TAB, "Close Editor Tab"),
                new KeyAction(NEXT_TAB, "Next Editor Tab"),
                new KeyAction(PREVIOUS_TAB, "Previous Editor Tab"),
                new KeyAction(DEFINITION, "Go to Definition"),
                new KeyAction(QUICK_DEFINITION, "Quick Definition"),
                new KeyAction(USAGES, "Find Usages"),
                new KeyAction(CALL_HIERARCHY, "Call Hierarchy"),
                new KeyAction(NEXT_PROBLEM, "Next Problem"),
                new KeyAction(PREVIOUS_PROBLEM, "Previous Problem"),
                new KeyAction(VCS_NEXT_CHANGE, "Next Change"),
                new KeyAction(VCS_PREVIOUS_CHANGE, "Previous Change"),
                new KeyAction(VCS_ROLLBACK_CHANGE, "Rollback Change"),
                new KeyAction(QUICK_FIX, "Quick Fix"),
                new KeyAction(COMPLETION, "Code Completion"),
                new KeyAction(QUICK_DOCUMENTATION, "Quick Documentation"),
                new KeyAction(GENERATE, "Generate"),
                new KeyAction(EXTRACT_VARIABLE, "Extract Variable"),
                new KeyAction(EXTRACT_METHOD, "Extract Method"),
                new KeyAction(EXTRACT_CONSTANT, "Extract Constant"),
                new KeyAction(ADD_TO_AGENT_CONTEXT, "Add to Agent Context"),
                new KeyAction(REFORMAT_CODE, "Reformat Code"),
                new KeyAction(OPTIMIZE_IMPORTS, "Optimize Imports"),
                new KeyAction(EDITOR_RENAME, "Rename Symbol"),
                new KeyAction(TOGGLE_IMPORT_FOLD, "Fold or Unfold Imports"),
                new KeyAction(FOLD, "Fold"),
                new KeyAction(UNFOLD, "Unfold"),
                new KeyAction(FOLD_ALL, "Fold All"),
                new KeyAction(UNFOLD_ALL, "Unfold All"),
                new KeyAction(TOGGLE_BREAKPOINT, "Toggle Line Breakpoint"),
                new KeyAction(EDIT_BREAKPOINT_CONDITION, "Edit Breakpoint Condition"),
                new KeyAction(GO_TO_FILE, "Go to File"),
                new KeyAction(GO_TO_CLASS, "Go to Class"),
                new KeyAction(GO_TO_SYMBOL, "Go to Symbol"),
                new KeyAction(FILE_STRUCTURE, "File Structure"),
                new KeyAction(GO_TO_LINE, "Go to Line"),
                new KeyAction(FOCUS_NAVIGATION_BAR, "Focus Navigation Bar"),
                new KeyAction(FIND_IN_FILES, "Find in Files"),
                new KeyAction(NAVIGATION_BACK, "Back"),
                new KeyAction(NAVIGATION_FORWARD, "Forward"),
                new KeyAction(RECENT_LOCATIONS, "Recent Locations"),
                new KeyAction(LAST_EDIT_LOCATION, "Last Edit Location"),
                new KeyAction(TYPE_HIERARCHY, "Type Hierarchy"),
                new KeyAction(PROJECT_WIDER, "Widen Project Panel"),
                new KeyAction(PROJECT_NARROWER, "Narrow Project Panel"),
                new KeyAction(BOTTOM_TALLER, "Grow Tool Windows"),
                new KeyAction(BOTTOM_SHORTER, "Shrink Tool Windows"),
                new KeyAction(FOCUS_EDITOR, "Focus Editor"),
                new KeyAction(SWITCH_THEME, "Switch Shell Theme"),
                new KeyAction(ACTIVATE_PROJECT, "Activate Project Tool Window"),
                new KeyAction(SHELL_SETTINGS, "Open Settings"),
                new KeyAction(IDEA_MCP_CONNECT, "Connect / Reconnect IntelliJ IDEA"),
                new KeyAction(RUN_DEBUG, "Debug Selected Configuration"),
                new KeyAction(RUN_EXECUTE, "Run Selected Configuration"),
                new KeyAction(RUN_REFRESH, "Refresh Run Configurations"),
                new KeyAction(RUN_CHOOSE_CONFIGURATION, "Choose Run Configuration"),
                new KeyAction(RUN_STOP, "Stop Current Run"),
                new KeyAction(MAVEN_TOGGLE_SKIP_TESTS, "Toggle Maven Skip Tests"),
                new KeyAction(MAVEN_REFRESH, "Refresh Maven Project"),
                new KeyAction(DEBUG_RESUME, "Resume Debug Session"),
                new KeyAction(DEBUG_PAUSE, "Pause Debug Session"),
                new KeyAction(DEBUG_STEP_OVER, "Step Over"),
                new KeyAction(DEBUG_STEP_INTO, "Step Into"),
                new KeyAction(DEBUG_STEP_OUT, "Step Out"),
                new KeyAction(DEBUG_RUN_TO_CURSOR, "Run to Cursor"),
                new KeyAction(DEBUG_SMART_STEP_INTO, "Smart Step Into"),
                new KeyAction(DEBUG_SET_VALUE, "Set Value of Selected Variable"),
                new KeyAction(DEBUG_EXCEPTION_UNCAUGHT, "Break on Uncaught Exceptions"),
                new KeyAction(DEBUG_EXCEPTION_CAUGHT, "Break on Caught Exceptions"),
                new KeyAction(DEBUG_VIEW_BREAKPOINTS, "View Breakpoints"),
                new KeyAction(DEBUG_REMOVE_ALL_BREAKPOINTS, "Remove All Breakpoints"),
                new KeyAction(TERMINAL_EXECUTE, "Execute Terminal Command"),
                new KeyAction(PROBLEMS_NAVIGATE, "Open Selected Problem"),
                new KeyAction(PROBLEMS_REFRESH, "Refresh Problems"),
                new KeyAction(PROBLEMS_SELECT_NEXT, "Select Next Problem"),
                new KeyAction(PROBLEMS_SELECT_PREVIOUS, "Select Previous Problem"),
                new KeyAction(PROBLEMS_FILTER_ALL, "Show All Problems"),
                new KeyAction(PROBLEMS_FILTER_ERRORS, "Show Problem Errors"),
                new KeyAction(PROBLEMS_FILTER_WARNINGS, "Show Problem Warnings"),
                new KeyAction(PROBLEMS_EXPAND, "Expand Problem Group"),
                new KeyAction(PROBLEMS_COLLAPSE, "Collapse Problem Group"),
                new KeyAction(PROBLEMS_TOGGLE, "Toggle Problem Group"),
                new KeyAction(EXTEND_SELECTION, "Extend Selection"),
                new KeyAction(SHRINK_SELECTION, "Shrink Selection"),
                new KeyAction(TOGGLE_BOOKMARK, "Toggle Bookmark"),
                new KeyAction(TOGGLE_BOOKMARK_WITH_MNEMONIC, "Toggle Bookmark with Mnemonic"),
                new KeyAction(SHOW_BOOKMARKS, "Show Bookmarks"));
    }

    public static List<KeyAction> projectActions() {
        return List.of(new KeyAction(PROJECT_NEW_FILE, "New Project File"),
                new KeyAction(PROJECT_NEW_DIRECTORY, "New Project Directory"),
                new KeyAction(PROJECT_RENAME, "Rename Project Entry"),
                new KeyAction(PROJECT_DELETE, "Delete Project Entry"),
                new KeyAction(PROJECT_REFRESH, "Refresh Project Tree"),
                new KeyAction(PROJECT_VIEW_MENU, "Project View Menu"),
                new KeyAction(PROJECT_NEW_MENU, "New Project Entry Menu"),
                new KeyAction(PROJECT_SELECT_OPENED_FILE, "Select Opened File in Project"),
                new KeyAction(PROJECT_EXPAND_ALL, "Expand All Project Entries"),
                new KeyAction(PROJECT_COLLAPSE_ALL, "Collapse All Project Entries"),
                new KeyAction(PROJECT_OPTIONS_MENU, "Project Options Menu"),
                new KeyAction(PROJECT_SHOW_HIDDEN, "Show Hidden Files"),
                new KeyAction(PROJECT_HIDE, "Hide Project Panel"));
    }

    /**
     * Actions of the diff viewer. They are in the palette but not among the shell actions, so the shell
     * never routes F7 globally: the diff tab handles its chords while it has the focus, also while a debug
     * session is suspended.
     */
    public static List<KeyAction> diffActions() {
        return List.of(new KeyAction(VCS_SHOW_DIFF, "Show Diff"),
                new KeyAction(DIFF_NEXT_HUNK, "Next Difference"),
                new KeyAction(DIFF_PREVIOUS_HUNK, "Previous Difference"),
                new KeyAction(DIFF_TOGGLE_UNIFIED, "Toggle Unified Diff"));
    }

    /**
     * Version control actions of the VCS menu, labelled as in the menu so the palette finds each one by its
     * menu label. Show Diff is in {@link #diffActions()}. A disabled action keeps its row and shows the menu
     * reason as the hint.
     */
    public static List<KeyAction> vcsActions() {
        return List.of(new KeyAction(VCS_REFRESH, "Refresh"),
                new KeyAction(VCS_DIFF_WORKING_TREE, "Diff Working Tree"),
                new KeyAction(VCS_STAGE, "Stage Active File..."),
                new KeyAction(VCS_UNSTAGE, "Unstage Active File..."),
                new KeyAction(VCS_COMMIT, "Commit Staged Changes..."),
                new KeyAction(VCS_SWITCH_BRANCH, "Switch Branch..."));
    }

    private KeyActions() {
    }

    /**
     * Action id of the activation action for one tool window, derived from the
     * stable window id: {@code run} becomes {@code ActivateRunToolWindow} and
     * {@code acp.agents} becomes {@code ActivateAcpAgentsToolWindow}. The keymap
     * binds the triggers and the shell resolves the dispatching from the same
     * derivation, so both stay in sync when a tool window is added.
     */
    public static String activateToolWindow(String toolWindowId) {
        return "Activate" + pascalCase(toolWindowId) + "ToolWindow";
    }

    public static String toggleToolWindow(String toolWindowId) {
        return "Toggle" + pascalCase(toolWindowId) + "ToolWindow";
    }

    /**
     * The ids of the actions whose shell chords survive a capturing window:
     * the palette, the help overlay and every tool window activation. The
     * keymap keeps a second binding set with exactly these actions, their
     * chords only, so the shell can allow them while an input has focus.
     */
    public static Set<String> reservedActionIds(List<ToolWindow> toolWindows) {
        Set<String> reserved = new LinkedHashSet<>(List.of(SEARCH_EVERYWHERE, KEYMAP_HELP));
        shellActions().stream().map(KeyAction::id)
                .filter(id -> !OPEN_FILE.equals(id) && !CLIPBOARD_ACTIONS.contains(id) && !SELECT_ALL.equals(id)
                        && !GO_TO_CLASS.equals(id))
                .forEach(reserved::add);
        for (ToolWindow toolWindow : toolWindows) {
            reserved.add(activateToolWindow(toolWindow.id()));
            reserved.add(toggleToolWindow(toolWindow.id()));
        }
        return reserved;
    }

    private static String pascalCase(String value) {
        StringBuilder id = new StringBuilder();
        for (String token : value.split("[-._]")) {
            if (token.isEmpty()) {
                continue;
            }
            id.append(Character.toUpperCase(token.charAt(0))).append(token.substring(1));
        }
        return id.toString();
    }
}
