package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.tui.keymap.CommandPalette;
import dev.omatheusmesmo.vintelli.tui.keymap.KeyAction;
import dev.omatheusmesmo.vintelli.tui.keymap.KeyActions;
import dev.omatheusmesmo.vintelli.tui.keymap.Keymap;
import dev.omatheusmesmo.vintelli.tui.keymap.KeymapProfile;
import dev.omatheusmesmo.vintelli.tui.menu.MenuEntry;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShellMenuCatalogTest {

    private static final class FakeHost implements ShellMenuCatalog.Host {

        boolean editorAvailable = true;
        boolean documentOpen;
        boolean dirtyEditorTab;
        int projectFileCount = 3;
        boolean projectSearchAvailable = true;
        String navigationUnavailable = "";
        boolean ideaConnectInProgress;
        String vcsUnavailable = "";
        boolean vcsWriteInProgress;

        @Override
        public boolean editorAvailable() {
            return editorAvailable;
        }

        @Override
        public boolean documentOpen() {
            return documentOpen;
        }

        @Override
        public boolean dirtyEditorTab() {
            return dirtyEditorTab;
        }

        @Override
        public int projectFileCount() {
            return projectFileCount;
        }

        @Override
        public boolean projectSearchAvailable() {
            return projectSearchAvailable;
        }

        @Override
        public String navigationUnavailableReason() {
            return navigationUnavailable;
        }

        @Override
        public List<ToolWindow> toolWindows() {
            return List.of();
        }

        @Override
        public boolean ideaConnectInProgress() {
            return ideaConnectInProgress;
        }

        @Override
        public String vcsUnavailableReason() {
            return vcsUnavailable;
        }

        @Override
        public boolean vcsWriteInProgress() {
            return vcsWriteInProgress;
        }
    }

    private final FakeHost host = new FakeHost();

    private List<MenuEntry> entries() {
        return new ShellMenuCatalog(host).entries();
    }

    private String reasonOf(List<MenuEntry> entries, String actionId) {
        return entries.stream().filter(entry -> entry.actionId().equals(actionId)).findFirst()
                .orElseThrow().unavailableReason();
    }

    @Test
    void editorActionsNeedTheBuiltinEditorThenAnOpenDocument() {
        host.editorAvailable = false;
        assertEquals("Built-in editor unavailable", reasonOf(entries(), KeyActions.OPEN_FILE));
        assertEquals("Built-in editor unavailable", reasonOf(entries(), KeyActions.SAVE));

        host.editorAvailable = true;
        assertEquals("Open a project file first", reasonOf(entries(), KeyActions.SAVE));
        assertEquals("", reasonOf(entries(), KeyActions.OPEN_FILE));

        host.documentOpen = true;
        assertEquals("", reasonOf(entries(), KeyActions.SAVE));
    }

    @Test
    void openSelectedFileNeedsAProjectFile() {
        host.projectFileCount = 0;

        assertEquals("No project files found", reasonOf(entries(), KeyActions.OPEN_FILE));
    }

    @Test
    void searchEntriesReportTheMissingProjectSearch() {
        host.projectSearchAvailable = false;

        assertEquals("Project search unavailable", reasonOf(entries(), KeyActions.GO_TO_FILE));
        assertEquals("Project search unavailable", reasonOf(entries(), KeyActions.FIND_IN_FILES));
    }

    @Test
    void goToLineInTheNavigateMenuNeedsAnOpenDocument() {
        assertEquals("Open a project file first", reasonOf(entries(), KeyActions.GO_TO_LINE));

        host.documentOpen = true;

        assertEquals("", reasonOf(entries(), KeyActions.GO_TO_LINE));
    }

    @Test
    void vcsWritesAreBlockedByAGitOperationAndByDirtyTabsForBranches() {
        host.documentOpen = true;
        host.vcsWriteInProgress = true;

        assertEquals("A Git operation is already running", reasonOf(entries(), KeyActions.VCS_COMMIT));

        host.vcsWriteInProgress = false;
        host.dirtyEditorTab = true;

        assertEquals("Save or close dirty editor tabs before switching branches",
                reasonOf(entries(), KeyActions.VCS_SWITCH_BRANCH));
    }

    @Test
    void ideaConnectIsBlockedWhileAConnectionRuns() {
        host.ideaConnectInProgress = true;

        assertEquals("IDEA MCP connection is already in progress", reasonOf(entries(), KeyActions.IDEA_MCP_CONNECT));
    }

    @Test
    void everyMenuEntryWithAnActionIsInTheKeymapCatalogAndFoundByItsLabelInThePalette() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, List.of());
        for (MenuEntry entry : entries()) {
            assertTrue(keymap.actions().stream().anyMatch(action -> action.id().equals(entry.actionId())),
                    "menu entry '" + entry.label() + "' has no action '" + entry.actionId() + "' in the keymap catalog");
            assertTrue(paletteIdsFor(keymap, entry.label()).contains(entry.actionId()),
                    "Search Everywhere does not find '" + entry.label() + "' as " + entry.actionId());
        }
    }

    @Test
    void aDisabledActionShowsTheSameReasonInThePaletteAsInTheMenu() {
        host.vcsUnavailable = "Version control provider unavailable";
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, List.of());
        List<KeyAction> palette = ShellMenuCatalog.withMenuReasons(keymap.actions(), entries());

        assertEquals("Version control provider unavailable", paletteReasonOf(palette, KeyActions.VCS_DIFF_WORKING_TREE));
        for (MenuEntry entry : entries()) {
            assertEquals(entry.unavailableReason(), paletteReasonOf(palette, entry.actionId()),
                    "the palette reason of " + entry.actionId() + " differs from the menu");
        }
    }

    private static String paletteReasonOf(List<KeyAction> palette, String actionId) {
        return palette.stream().filter(action -> action.id().equals(actionId)).findFirst().orElseThrow()
                .unavailableReason();
    }

    private static Set<String> paletteIdsFor(Keymap keymap, String query) {
        Set<String> ids = new LinkedHashSet<>();
        for (int down = 0; down < keymap.actions().size(); down++) {
            CommandPalette palette = new CommandPalette(keymap.actions(), keymap);
            palette.open();
            for (char character : query.toCharArray()) {
                palette.handleKey(KeyEvent.ofChar(character));
            }
            for (int move = 0; move < down; move++) {
                palette.handleKey(KeyEvent.ofKey(KeyCode.DOWN));
            }
            palette.handleKey(KeyEvent.ofKey(KeyCode.ENTER)).ifPresent(action -> ids.add(action.id()));
        }
        return ids;
    }

    @Test
    void quitIsAlwaysAvailableAndEveryEntryNamesItsMenu() {
        List<MenuEntry> entries = entries();

        assertTrue(entries.stream().anyMatch(entry -> entry.actionId().equals(KeyActions.QUIT) && entry.enabled()));
        assertTrue(entries.stream().allMatch(entry -> !entry.menu().isBlank()));
    }
}
