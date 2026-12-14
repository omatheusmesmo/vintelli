package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.DebugCapability;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuiltinEditorBreakpointsViewTest {

    @TempDir
    Path project;

    @Test
    void removingABreakpointUpdatesTheStoreTheGutterAndTheSessionSet() throws Exception {
        Path first = write("First.java", "class First {\n  void run() {}\n}\n");
        Path second = write("Second.java", "class Second {\n  void run() {}\n}\n");
        Path session = project.resolve("editor.properties");
        DebugProviderFixture.RecordingDebug debug = new DebugProviderFixture.RecordingDebug(false);
        BuiltinEditor editor = DebugProviderFixture.editor(project, session, debug);
        editor.open(new OpenRequest(first, 1));
        assertTrue(editor.toggleBreakpoint(1));
        editor.open(new OpenRequest(second, 1));
        assertTrue(editor.toggleBreakpoint(1));
        awaitSent(debug, first, List.of(2));
        awaitSent(debug, second, List.of(2));

        assertTrue(editor.removeBreakpoint(first.toRealPath(), 1));

        awaitSent(debug, first, List.of());
        editor.open(new OpenRequest(first, 1));
        assertTrue(editor.breakpoints(editor.document()).isEmpty(), "the gutter drops the removed breakpoint");
        BuiltinEditor restored = DebugProviderFixture.editor(project, session, null);
        assertEquals(List.of(second.toRealPath()), restored.breakpointLocations().stream()
                .map(BuiltinEditor.ProjectBreakpoint::file).toList(), "the store keeps only the other file");
    }

    @Test
    void aDisabledBreakpointIsKeptInTheGutterAndTheStoreButNeverSentToTheProvider() throws Exception {
        Path source = write("Disabled.java", "class Disabled {\n  void a() {}\n  void b() {}\n}\n");
        Path session = project.resolve("editor.properties");
        DebugProviderFixture.RecordingDebug debug = new DebugProviderFixture.RecordingDebug(false);
        BuiltinEditor editor = DebugProviderFixture.editor(project, session, debug);
        editor.open(new OpenRequest(source, 1));
        assertTrue(editor.toggleBreakpoint(1));
        assertTrue(editor.toggleBreakpoint(2));
        awaitSent(debug, source, List.of(2, 3));

        assertTrue(editor.setBreakpointEnabled(source.toRealPath(), 1, false));

        awaitSent(debug, source, List.of(3));
        assertTrue(debug.sent(source.toRealPath().toString()).stream().allMatch(DebugCapability.SourceBreakpoint::enabled));
        assertFalse(editor.breakpoints(editor.document()).get(1).enabled(), "the gutter keeps the disabled breakpoint");

        BuiltinEditor restored = DebugProviderFixture.editor(project, session, null);
        List<BuiltinEditor.ProjectBreakpoint> locations = restored.breakpointLocations();
        assertEquals(List.of(1, 2), locations.stream().map(BuiltinEditor.ProjectBreakpoint::row).toList());
        assertFalse(locations.getFirst().breakpoint().enabled(), "the disabled flag survives a restart");

        assertTrue(editor.setBreakpointEnabled(source.toRealPath(), 1, true));
        awaitSent(debug, source, List.of(2, 3));
    }

    @Test
    void removeAllBreakpointsClearsEveryFileInTheStoreAndTheProvider() throws Exception {
        Path first = write("Alpha.java", "class Alpha {\n  void run() {}\n}\n");
        Path second = write("Beta.java", "class Beta {\n  void run() {}\n}\n");
        Path session = project.resolve("editor.properties");
        DebugProviderFixture.RecordingDebug debug = new DebugProviderFixture.RecordingDebug(false);
        BuiltinEditor editor = DebugProviderFixture.editor(project, session, debug);
        editor.open(new OpenRequest(first, 1));
        assertTrue(editor.toggleBreakpoint(1));
        editor.open(new OpenRequest(second, 1));
        assertTrue(editor.toggleBreakpoint(1));
        awaitSent(debug, second, List.of(2));

        assertEquals(2, editor.removeAllBreakpoints());

        awaitSent(debug, first, List.of());
        awaitSent(debug, second, List.of());
        assertTrue(DebugProviderFixture.editor(project, session, null).breakpointLocations().isEmpty());
    }

    @Test
    void aDisabledBreakpointIsDrawnInTheDisabledGutterRoleAndAnEnabledOneInItsOwn() throws Exception {
        Path source = write("Gutter.java", "class Gutter {\n  void a() {}\n  void b() {}\n}\n");
        BuiltinEditor editor = DebugProviderFixture.editor(project, null, null);
        editor.open(new OpenRequest(source, 1));
        assertTrue(editor.toggleBreakpoint(1));
        assertTrue(editor.toggleBreakpoint(2));
        assertTrue(editor.setBreakpointEnabled(source, 1, false));

        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(new ShellThemes("dark", (Path) null).engine());
        Rect area = new Rect(0, 0, 30, 6);
        Buffer buffer = Buffer.empty(area);
        editor.element().render(Frame.forTesting(buffer), area, context);

        Color disabled = EditorElement.roleStyle(context, "editor-breakpoint-disabled").fg().orElse(null);
        Color pending = EditorElement.roleStyle(context, "editor-breakpoint-pending").fg().orElse(null);
        assertNotEquals(null, disabled, "the dark theme styles the disabled role");
        assertNotEquals(pending, disabled, "a disabled breakpoint is not drawn like a pending one");
        assertEquals(disabled, buffer.get(0, 1).style().fg().orElse(null));
        assertEquals(pending, buffer.get(0, 2).style().fg().orElse(null));
    }

    @AfterEach
    void waitForBackgroundPersistence() throws Exception {
        long previous = -1;
        int stable = 0;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (stable < 6 && System.nanoTime() < deadline) {
            long current = modificationStamp();
            stable = current == previous ? stable + 1 : 0;
            previous = current;
            Thread.sleep(50);
        }
    }

    private long modificationStamp() throws IOException {
        try (Stream<Path> files = Files.walk(project)) {
            return files.mapToLong(file -> {
                try {
                    return Files.getLastModifiedTime(file).toMillis() + Files.size(file);
                } catch (IOException gone) {
                    return 0L;
                }
            }).sum();
        }
    }

    private Path write(String name, String contents) throws IOException {
        Path file = project.resolve(name);
        Files.writeString(file, contents);
        return file.toRealPath();
    }

    private static void awaitSent(DebugProviderFixture.RecordingDebug debug, Path file, List<Integer> lines)
            throws InterruptedException, IOException {
        String key = file.toRealPath().toString();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!lines.equals(linesSent(debug, key)) && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(lines, linesSent(debug, key));
    }

    private static List<Integer> linesSent(DebugProviderFixture.RecordingDebug debug, String key) {
        return debug.sent(key).stream().map(DebugCapability.SourceBreakpoint::line).toList();
    }
}
