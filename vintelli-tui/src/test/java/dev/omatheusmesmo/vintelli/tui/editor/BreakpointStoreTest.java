package dev.omatheusmesmo.vintelli.tui.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;

import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.io.Reader;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BreakpointStoreTest {

    @TempDir
    Path temporary;

    @Test
    void roundTripsSortedProjectRelativeLocationsAndDoesNotLeakIntoAnotherProject() throws Exception {
        Path firstProject = temporary.resolve("first");
        Path secondProject = temporary.resolve("second");
        Files.createDirectories(firstProject);
        Files.createDirectories(secondProject);
        Path storeFile = temporary.resolve("settings/breakpoints.properties");
        BreakpointStore store = new BreakpointStore(storeFile);
        Path canonicalProject = firstProject.toRealPath();
        List<BreakpointStore.Source> sources = List.of(
                new BreakpointStore.Source(firstProject.resolve("src/Z.java"), List.of(9)),
                new BreakpointStore.Source(firstProject.resolve("src/A.java"), List.of(2)),
                new BreakpointStore.Source(firstProject.resolve("src/Removed.java"), List.of()));

        store.save(firstProject, sources);

        assertEquals(List.of(new BreakpointStore.Source(canonicalProject.resolve("src/A.java"), List.of(2)),
                new BreakpointStore.Source(canonicalProject.resolve("src/Removed.java"), List.of()),
                new BreakpointStore.Source(canonicalProject.resolve("src/Z.java"), List.of(9))), store.load(firstProject));
        assertTrue(store.load(secondProject).isEmpty());
    }

    @Test
    void persistsDisabledLinesAndLoadsStoresWrittenBeforeTheFlagAsEnabled() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("disabled"));
        Path storeFile = temporary.resolve("settings/disabled.properties");
        BreakpointStore store = new BreakpointStore(storeFile);
        Path canonicalProject = project.toRealPath();
        store.save(project, List.of(new BreakpointStore.Source(project.resolve("src/A.java"), List.of(2, 5),
                Map.of(), Map.of(), Map.of(), Set.of(5))));

        BreakpointStore.Source restored = store.load(project).getFirst();
        assertEquals(List.of(2, 5), restored.lines());
        assertEquals(Set.of(5), restored.disabledLines());

        Properties legacy = new Properties();
        legacy.setProperty("project", canonicalProject.toString());
        legacy.setProperty("source.count", "1");
        legacy.setProperty("breakpoint.0.file", "src/A.java");
        legacy.setProperty("breakpoint.0.lineCount", "2");
        legacy.setProperty("breakpoint.0.line.0", "2");
        legacy.setProperty("breakpoint.0.line.1", "5");
        Files.createDirectories(storeFile.getParent());
        try (Writer writer = Files.newBufferedWriter(storeFile, StandardCharsets.UTF_8)) {
            legacy.store(writer, "written before the disabled flag");
        }
        assertEquals(Set.of(), new BreakpointStore(storeFile).load(project).getFirst().disabledLines());
    }

    @Test
    void rejectsStoredLocationsThatEscapeThroughProjectSymlinks() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        Path outside = Files.createDirectories(temporary.resolve("outside"));
        Path link = project.resolve("linked");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (UnsupportedOperationException | java.io.IOException | SecurityException unavailable) {
            Assumptions.assumeTrue(false, "Symbolic links are unavailable");
        }
        Path storeFile = temporary.resolve("settings/breakpoints.properties");
        Files.createDirectories(storeFile.getParent());
        Properties properties = new Properties();
        properties.setProperty("project", project.toRealPath().toString());
        properties.setProperty("count", "1");
        properties.setProperty("breakpoint.0.file", "linked/Secret.java");
        properties.setProperty("breakpoint.0.line", "4");
        try (Writer writer = Files.newBufferedWriter(storeFile, StandardCharsets.UTF_8)) {
            properties.store(writer, "test");
        }

        assertTrue(new BreakpointStore(storeFile).load(project).isEmpty());
    }

    @Test
    void roundTripsConditionsOnlyForStoredBreakpointLinesAndDropsInvalidOnes() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("conditioned"));
        Path storeFile = temporary.resolve("settings/conditions.properties");
        BreakpointStore store = new BreakpointStore(storeFile);
        Path canonicalProject = project.toRealPath();
        store.save(project, List.of(new BreakpointStore.Source(project.resolve("src/Main.java"), List.of(3, 7),
                Map.of(3, "  count > 3  ", 7, "   "))));

        List<BreakpointStore.Source> restored = store.load(project);

        assertEquals(Map.of(3, "count > 3"), restored.getFirst().conditions());
        assertEquals(List.of(3, 7), restored.getFirst().lines());

        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(storeFile, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        properties.setProperty("breakpoint.0.condition.99", "orphan > 0");
        properties.setProperty("breakpoint.0.condition.3", "x".repeat(501));
        try (Writer writer = Files.newBufferedWriter(storeFile, StandardCharsets.UTF_8)) {
            properties.store(writer, null);
        }

        List<BreakpointStore.Source> tampered = store.load(project);

        assertTrue(tampered.getFirst().conditions().isEmpty(), "a condition without a stored line or beyond the bound is dropped");
        assertEquals(canonicalProject.resolve("src/Main.java"), tampered.getFirst().file());
    }

    @Test
    void roundTripsLogMessagesAndHitConditionsOnlyForStoredLinesAndDropsInvalidOnes() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("logpoints"));
        Path storeFile = temporary.resolve("settings/logpoints.properties");
        BreakpointStore store = new BreakpointStore(storeFile);
        store.save(project, List.of(new BreakpointStore.Source(project.resolve("src/Main.java"), List.of(3, 7),
                Map.of(), Map.of(3, "  count={count}  ", 7, "   "), Map.of(3, ">= 2", 7, "  "))));

        BreakpointStore.Source restored = store.load(project).getFirst();

        assertEquals(Map.of(3, "count={count}"), restored.logMessages());
        assertEquals(Map.of(3, ">= 2"), restored.hitConditions());

        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(storeFile, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        properties.setProperty("breakpoint.0.logMessage.99", "orphan");
        properties.setProperty("breakpoint.0.logMessage.3", "x".repeat(501));
        properties.setProperty("breakpoint.0.hitCondition.3", "often");
        try (Writer writer = Files.newBufferedWriter(storeFile, StandardCharsets.UTF_8)) {
            properties.store(writer, null);
        }

        BreakpointStore.Source tampered = store.load(project).getFirst();

        assertTrue(tampered.logMessages().isEmpty(), "a log message without a stored line or beyond the bound is dropped");
        assertTrue(tampered.hitConditions().isEmpty(), "a hit count that is not a number is dropped");
    }
}
