package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.ProjectFileOperations;
import dev.omatheusmesmo.vintelli.api.capability.VersionControlCapability;
import dev.omatheusmesmo.vintelli.api.dependencies.ProjectDependencyGraph;
import dev.omatheusmesmo.vintelli.api.dependencies.ProjectDependencyGraphProvider;
import dev.omatheusmesmo.vintelli.api.search.ProjectSearch;
import dev.omatheusmesmo.vintelli.tui.icons.JavaTypeKinds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectTreeControllerTest {

    private static final String EXTERNAL_LIBRARIES = ".vintelli-external-libraries";

    @TempDir
    Path root;

    private final List<String> statuses = new ArrayList<>();

    private ProjectTreeController controllerWithProject() throws IOException {
        return controllerWithFiles("src/main/A.java", "README.md");
    }

    private ProjectTreeController controllerWithFiles(String... relatives) throws IOException {
        ProjectTreeController controller = controllerBeforeStart(null, relatives);
        controller.start();
        controller.refresh(true);
        return controller;
    }

    private ProjectTreeController controllerBeforeStart(ProjectDependencyGraphProvider dependencyGraphProvider,
            String... relatives) throws IOException {
        for (String relative : relatives) {
            Path file = root.resolve(relative);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "content");
        }
        ProjectTreeController[] created = new ProjectTreeController[1];
        created[0] = new ProjectTreeController(root, new ShellState(), search(root), fileOperations(root),
                statuses::add, () -> created[0].refresh(true), () -> { }, JavaTypeKinds.ofFiles(),
                dependencyGraphProvider);
        return created[0];
    }

    private static ProjectDependencyGraphProvider dependencyGraphs(ProjectDependencyGraph graph) {
        return new ProjectDependencyGraphProvider() {
            @Override
            public boolean supports(Path projectRoot) {
                return true;
            }

            @Override
            public ProjectDependencyGraph read(Path projectRoot) {
                return graph;
            }
        };
    }

    private static ProjectDependencyGraph resolvedGraph() {
        ProjectDependencyGraph.LibraryDependency library = new ProjectDependencyGraph.LibraryDependency(
                "org.example", "library", "1.0", "compile", ProjectDependencyGraph.Disposition.RESOLVED, null,
                List.of());
        return new ProjectDependencyGraph(
                List.of(new ProjectDependencyGraph.Module("vintelli", List.of(library))), true, "");
    }

    private static ProjectSearch search(Path root) {
        return new ProjectSearch() {
            @Override
            public ProjectSearch.SearchTask files(String query, Consumer<List<ProjectSearch.FileMatch>> results) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ProjectSearch.SearchTask text(String query, boolean regex, Consumer<List<ProjectSearch.TextMatch>> results) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<Path> listFiles() {
                return relativeEntries(root, Files::isRegularFile);
            }

            @Override
            public List<Path> listDirectories() {
                return relativeEntries(root, path -> Files.isDirectory(path) && !path.equals(root));
            }
        };
    }

    private static List<Path> relativeEntries(Path root, Predicate<Path> keep) {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(keep).map(root::relativize).toList();
        } catch (IOException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static ProjectFileOperations fileOperations(Path root) {
        return new ProjectFileOperations() {
            @Override
            public CapabilityResult<Path> createFile(Path directory, String name) {
                throw new UnsupportedOperationException();
            }

            @Override
            public CapabilityResult<Path> createDirectory(Path directory, String name) {
                throw new UnsupportedOperationException();
            }

            @Override
            public CapabilityResult<Path> rename(Path entry, String name) {
                throw new UnsupportedOperationException();
            }

            @Override
            public CapabilityResult<Path> delete(Path entry) {
                try {
                    Files.delete(root.resolve(entry));
                    return CapabilityResult.ok(entry);
                } catch (IOException failure) {
                    throw new IllegalStateException(failure);
                }
            }
        };
    }

    @Test
    void expandShowsChildrenAndCollapseHidesThem() throws IOException {
        ProjectTreeController controller = controllerWithProject();
        controller.selectPath("src");
        controller.expandSelected();
        assertTrue(controller.files().contains("src/main/A.java"), "expanding src should list the file under its chain");
        assertEquals("Expanded src/main", statuses.getLast());
        controller.collapseSelected();
        assertFalse(controller.files().contains("src/main/A.java"), "collapsing src should hide the file under its chain");
        assertEquals("Collapsed src/main", statuses.getLast());
    }

    @Test
    void aFolderWithOnlyFolderChildrenSharesOneRowNamedAfterItsLastFolder() throws IOException {
        String tui = "src/main/java/dev/omatheusmesmo/vintelli/tui";
        ProjectTreeController controller = controllerWithFiles(tui + "/ProjectPanel.java", "README.md");
        assertEquals(List.of(tui, "README.md"), controller.files());
        assertEquals(tui, controller.visibleNodes().getFirst().compactName());
        assertEquals(0, controller.visibleNodes().getFirst().depth());
        controller.selectPath("src");
        assertEquals(Optional.of(tui), controller.selectedRelative());
    }

    @Test
    void expandingACompactedRowOpensItsLastFolderAndCollapsingClosesIt() throws IOException {
        String tui = "src/main/java/dev/omatheusmesmo/vintelli/tui";
        ProjectTreeController controller = controllerWithFiles(tui + "/ProjectPanel.java", "README.md");
        controller.selectPath("src");
        controller.expandSelected();
        assertEquals(List.of(tui, tui + "/ProjectPanel.java", "README.md"), controller.files());
        assertEquals("Expanded " + tui, statuses.getLast());
        controller.collapseSelected();
        assertEquals(List.of(tui, "README.md"), controller.files());
        assertEquals("Collapsed " + tui, statuses.getLast());
        assertTrue(controller.activateSelected().isEmpty());
        assertEquals(List.of(tui, tui + "/ProjectPanel.java", "README.md"), controller.files(),
                "Enter on the compacted row toggles it like its chevron");
    }

    @Test
    void aChainStopsAtAFolderWithSeveralChildrenAndAtAFile() throws IOException {
        ProjectTreeController controller = controllerWithFiles(
                "src/main/java/dev/api/Api.java", "src/main/java/dev/tui/Tui.java", "lib/Main.java", "lib/Tool.java");
        assertEquals(List.of("lib", "src/main/java/dev"), controller.files());
        controller.selectPath("src");
        controller.expandSelected();
        assertEquals(List.of("lib", "src/main/java/dev", "src/main/java/dev/api", "src/main/java/dev/tui"),
                controller.files(), "a folder with two folder children starts its own rows");
        controller.selectPath("src/main/java/dev/api");
        controller.expandSelected();
        assertTrue(controller.files().contains("src/main/java/dev/api/Api.java"));
        assertEquals("src/main/java/dev/api", controller.selectedRelative().orElseThrow());
    }

    @Test
    void aChainEndsAtAFolderWhoseOnlyChildIsAFile() throws IOException {
        ProjectTreeController controller = controllerWithFiles("src/main/Main.java");
        assertEquals(List.of("src/main"), controller.files());
        controller.selectPath("src/main");
        controller.expandSelected();
        assertEquals(List.of("src/main", "src/main/Main.java"), controller.files());
    }

    @Test
    void anExpandedChainStaysOpenWhenANewSiblingBreaksIt() throws IOException {
        ProjectTreeController controller = controllerWithFiles("src/main/java/Main.java");
        controller.selectPath("src");
        controller.expandSelected();
        assertEquals(List.of("src/main/java", "src/main/java/Main.java"), controller.files());
        Path sibling = root.resolve("src/main/resources/data.txt");
        Files.createDirectories(sibling.getParent());
        Files.writeString(sibling, "content");
        controller.refresh(true);
        assertEquals(List.of("src/main", "src/main/java", "src/main/java/Main.java", "src/main/resources"),
                controller.files(), "the folders that were open stay open once the chain is broken");
    }

    @Test
    void theHorizontalOffsetShowsTheEndOfALongRowAndReturnsWhenItFits() throws IOException {
        ProjectTreeController controller = controllerWithProject();
        controller.trackColumn(50, 20, 30);
        assertEquals(30, controller.leftColumn());
        controller.trackColumn(20, 20, 30);
        assertEquals(0, controller.leftColumn());
        controller.trackColumn(10, 20, 30);
        assertEquals(0, controller.leftColumn());
    }

    @Test
    void aSelectedRowThatOnlyOverflowsItsEndIsClippedWithoutMovingTheOffset() throws IOException {
        ProjectTreeController controller = controllerWithProject();
        controller.trackColumn(24, 20, 10);
        assertEquals(0, controller.leftColumn(), "the leading columns of the shallow rows stay");
        assertTrue(controller.selectedClipped());
        controller.trackColumn(30, 20, 10);
        assertEquals(10, controller.leftColumn(), "a row whose name would be hidden scrolls to show it");
        assertFalse(controller.selectedClipped());
    }

    @Test
    void revealExpandsTheDirectoriesOfAFileAndSelectsIt() throws IOException {
        ProjectTreeController controller = controllerWithProject();
        String relative = controller.expandToFile(root.resolve("src/main/A.java"));
        controller.refresh(true);
        controller.selectPath(relative);
        assertEquals(Optional.of("src/main/A.java"), controller.selectedRelative());
    }

    @Test
    void expandAllOpensEveryDirectoryAndCollapseAllFoldsThemBackToTheTopFolder() throws IOException {
        ProjectTreeController controller = controllerWithProject();
        controller.expandAll();
        assertEquals(List.of("src/main", "src/main/A.java", "README.md"), controller.files());
        assertEquals("Expanded all", statuses.getLast());

        controller.selectPath("src/main/A.java");
        controller.collapseAll();
        assertEquals(List.of("src/main", "README.md"), controller.files(), "collapse all folds every directory");
        assertEquals(Optional.of("src/main"), controller.selectedRelative(),
                "the selection moves to the top folder that holds the collapsed row");
        assertEquals("Collapsed all", statuses.getLast());
    }

    @Test
    void vcsStateIsReadPerRowAndPublishingMovesTheRevision() throws IOException {
        ProjectTreeController controller = controllerWithProject();
        long before = controller.revision();
        controller.publishVcsStates(Map.of("README.md", VersionControlCapability.State.MODIFIED));
        assertEquals(VersionControlCapability.State.MODIFIED, controller.vcsState("README.md"));
        assertNull(controller.vcsState("src"));
        assertTrue(controller.revision() > before, "a VCS publish should mark the rows as changed");
    }

    @Test
    void requestedDeleteWaitsForConfirmationAndCancelKeepsTheFile() throws IOException {
        ProjectTreeController controller = controllerWithProject();
        controller.selectPath("README.md");
        controller.requestDelete();
        assertTrue(controller.deletePending(), "delete should wait for confirmation");
        controller.cancelDelete();
        assertFalse(controller.deletePending());
        assertTrue(Files.exists(root.resolve("README.md")), "cancelled delete should keep the file");
    }

    @Test
    void confirmedDeleteRemovesTheFileAndClearsThePendingTarget() throws IOException {
        ProjectTreeController controller = controllerWithProject();
        controller.selectPath("README.md");
        controller.requestDelete();
        assertTrue(controller.confirmDelete());
        assertFalse(Files.exists(root.resolve("README.md")));
        assertFalse(controller.deletePending());
        assertFalse(controller.files().contains("README.md"));
    }

    @Test
    void theFirstProjectRowIsSelectedWhenTheFilesLoadBesideExternalLibraries() throws IOException {
        ProjectTreeController controller = controllerBeforeStart(dependencyGraphs(resolvedGraph()),
                "src/main/A.java", "README.md");
        controller.start();
        controller.refresh(true);
        assertEquals(EXTERNAL_LIBRARIES, controller.files().getLast(), "External Libraries is listed after the files");
        assertEquals(Optional.of("src/main"), controller.selectedRelative(),
                "the placeholder External Libraries row must not stay selected once the files load");
        assertEquals(0, controller.selected());
    }

    @Test
    void aSelectionTheUserMadeBeforeTheFilesLoadIsKept() throws IOException {
        ProjectTreeController controller = controllerBeforeStart(dependencyGraphs(resolvedGraph()),
                "src/main/A.java", "README.md");
        controller.start();
        controller.setSelection(0);
        controller.refresh(true);
        assertEquals(Optional.of(EXTERNAL_LIBRARIES), controller.selectedRelative(),
                "a row the user clicked before the files loaded stays selected");
    }

    @Test
    void aSelectionTheUserMovesOntoAfterTheFilesLoadIsKept() throws IOException {
        ProjectTreeController controller = controllerBeforeStart(dependencyGraphs(resolvedGraph()),
                "src/main/A.java", "README.md");
        controller.start();
        controller.refresh(true);
        controller.moveSelection(controller.fileCount() - 1);
        controller.refresh(true);
        assertEquals(Optional.of(EXTERNAL_LIBRARIES), controller.selectedRelative(),
                "a row the user moved onto stays selected when the tree is refreshed");
    }

    @Test
    void theExternalLibrariesFooterShowsTheStateWordAndCountsInsteadOfArtifactNames() {
        ProjectDependencyGraph.LibraryDependency missing = new ProjectDependencyGraph.LibraryDependency("example",
                "transitive", "2.0", "compile", ProjectDependencyGraph.Disposition.MISSING, null, List.of());
        ProjectDependencyGraph.LibraryDependency resolved = new ProjectDependencyGraph.LibraryDependency("example",
                "library", "1.2", "runtime", ProjectDependencyGraph.Disposition.RESOLVED, null, List.of(missing));
        ProjectDependencyGraph.LibraryDependency plain = new ProjectDependencyGraph.LibraryDependency("example",
                "library", "1.2", "runtime", ProjectDependencyGraph.Disposition.RESOLVED, null, List.of());
        ProjectDependencyGraph incomplete = new ProjectDependencyGraph(
                List.of(new ProjectDependencyGraph.Module("demo", List.of(resolved))), false,
                "Incomplete offline graph: example:transitive:2.0");
        ProjectDependencyGraph complete = new ProjectDependencyGraph(
                List.of(new ProjectDependencyGraph.Module("demo", List.of(plain))), true,
                "Offline dependency metadata");
        ProjectDependencyGraph failed = new ProjectDependencyGraph(List.of(), false, "Maven settings are unreadable");

        assertEquals("1 module, 2 libraries, 1 not cached", ProjectTreeController.footerStatus(incomplete));
        assertEquals("Offline: 1 module, 1 library", ProjectTreeController.footerStatus(complete));
        assertEquals("Maven settings are unreadable", ProjectTreeController.footerStatus(failed));
    }

    @Test
    void finishingTheDependencyLoadAfterTheFilesLoadKeepsTheSelection() throws IOException {
        ProjectTreeController controller = controllerBeforeStart(dependencyGraphs(resolvedGraph()),
                "src/main/A.java", "README.md");
        controller.start();
        controller.refresh(true);
        controller.finishDependencyLoad(resolvedGraph());
        assertEquals(Optional.of("src/main"), controller.selectedRelative());
        assertEquals(0, controller.selected());
    }
}
