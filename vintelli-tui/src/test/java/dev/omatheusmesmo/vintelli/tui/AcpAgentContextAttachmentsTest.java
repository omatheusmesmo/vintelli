package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.ContextAttachment;
import dev.omatheusmesmo.vintelli.api.search.ProjectSearch;
import dev.omatheusmesmo.vintelli.api.search.ProjectSearch.FileMatch;
import dev.omatheusmesmo.vintelli.api.search.ProjectSearch.TextMatch;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.keymap.KeyActions;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AcpAgentContextAttachmentsTest {

    private static final Rect AREA = new Rect(0, 0, 100, 20);

    @Test
    void backspaceOnAnEmptyInputRemovesTheLastChipAndTypedTextFirst() {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, new RecordingChat(), new UiWorkQueue());
        window.addContext(ContextAttachment.wholeFile(Path.of("Alpha.java"), "alpha"));
        window.addContext(ContextAttachment.lines(Path.of("Beta.java"), 2, 4, "beta"));
        assertTrue(render(window, themes).contains("[Beta.java:2-4]"), render(window, themes));

        window.handleKey(KeyEvent.ofChar('x'));
        window.handleKey(KeyEvent.ofKey(KeyCode.BACKSPACE));
        assertTrue(render(window, themes).contains("[Beta.java:2-4]"), "Backspace on typed text keeps the chips");

        window.handleKey(KeyEvent.ofKey(KeyCode.BACKSPACE));
        String afterOneRemoval = render(window, themes);
        assertTrue(afterOneRemoval.contains("[Alpha.java]"), afterOneRemoval);
        assertFalse(afterOneRemoval.contains("[Beta.java:2-4]"), afterOneRemoval);
    }

    @Test
    void chipsAreSentWithThePromptTextAndClearedAfterTheSend() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        RecordingChat chat = new RecordingChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, new UiWorkQueue());
        ContextAttachment selection = ContextAttachment.lines(Path.of("Beta.java"), 2, 4, "beta\ngamma");
        window.addContext(selection);
        window.handleKey(KeyEvent.ofChar('h'));

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (chat.sent.isEmpty() && System.nanoTime() < deadline) {
            window.performAction(KeyActions.ACP_CHAT_SEND, null);
            Thread.sleep(10);
        }

        assertEquals(List.of(new Sent("h", List.of(selection))), List.copyOf(chat.sent));
        assertFalse(render(window, themes).contains("[Beta.java:2-4]"), "the chip leaves the input once sent");
    }

    @Test
    void webSurfaceCannotAddTheEditorFileToAnAgentSession(@TempDir Path project) throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        RecordingChat chat = new RecordingChat();
        VintelliShell shell = editorShell(project, themes, chat);

        shell.handle(KeyEvent.ofChar('a', KeyModifiers.of(true, true, false)), ActionSurface.WEB);

        assertFalse(chat.opened.await(100, TimeUnit.MILLISECONDS), "web input must not start an agent for the editor file");
    }

    @Test
    void tuiSurfaceAddsTheEditorFileAndStartsTheAgent(@TempDir Path project) throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        RecordingChat chat = new RecordingChat();
        VintelliShell shell = editorShell(project, themes, chat);

        shell.handle(KeyEvent.ofChar('a', KeyModifiers.of(true, true, false)), ActionSurface.TUI);

        assertTrue(chat.opened.await(5, TimeUnit.SECONDS), "the TUI surface opens the agent for the editor file");
    }

    private static VintelliShell editorShell(Path project, ShellThemes themes, RecordingChat chat) throws Exception {
        Path main = Files.writeString(project.resolve("Main.java"), "alpha");
        BuiltinEditor editor = new BuiltinEditor(project, null, themes::editorPalette);
        editor.open(new EditorBridge.OpenRequest(main, 0));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, new UiWorkQueue());
        return new VintelliShell(ShellConfig.of(List.of(window, editor), new ShellState(), themes));
    }

    @Test
    void atMentionAttachesTheSelectedProjectFileInsteadOfSending() {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        RecordingChat chat = new RecordingChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, new UiWorkQueue(),
                new FixedFiles(List.of(Path.of("src/Main.java"))));
        window.addContext(ContextAttachment.wholeFile(Path.of("Alpha.java"), "alpha"));

        window.handleKey(KeyEvent.ofChar('@'));
        window.handleKey(KeyEvent.ofChar('M'));
        window.handleKey(KeyEvent.ofChar('a'));
        String popup = render(window, themes);
        assertTrue(popup.contains(Path.of("src/Main.java").toString()), popup);

        String action = window.actionForKey(KeyEvent.ofKey(KeyCode.ENTER));
        assertNotNull(action, "Enter attaches the selected file while the list is open");
        window.performAction(action, null);

        String attached = render(window, themes);
        assertTrue(attached.contains("[Main.java]"), attached);
        assertFalse(attached.contains("@Ma"), attached);
        assertTrue(chat.sent.isEmpty(), "Enter did not send the prompt");
    }

    private static String render(AcpAgentsToolWindow window, ShellThemes themes) {
        Buffer buffer = Buffer.empty(AREA);
        window.render(Frame.forTesting(buffer), AREA);
        StringBuilder text = new StringBuilder();
        for (int row = 0; row < buffer.height(); row++) {
            for (int column = 0; column < buffer.width(); column++) {
                text.append(buffer.get(column, row).symbol());
            }
            text.append('\n');
        }
        return text.toString();
    }

    private record Sent(String text, List<ContextAttachment> attachments) { }

    private record FixedFiles(List<Path> files) implements ProjectSearch {
        @Override
        public SearchTask files(String query, Consumer<List<FileMatch>> results) {
            results.accept(files.stream().map(file -> new FileMatch(file, 0)).toList());
            return finished();
        }

        @Override
        public SearchTask text(String query, boolean regex, Consumer<List<TextMatch>> results) {
            return finished();
        }

        @Override
        public List<Path> listFiles() {
            return files;
        }

        private static SearchTask finished() {
            return new SearchTask() {
                @Override public void cancel() { }
                @Override public boolean cancelled() { return false; }
                @Override public CompletionStage<Void> completion() { return CompletableFuture.completedFuture(null); }
            };
        }
    }

    private static final class RecordingChat implements AcpChatPort {
        private final List<Sent> sent = new CopyOnWriteArrayList<>();
        private final CountDownLatch opened = new CountDownLatch(1);

        @Override public boolean isConfigured() { return true; }
        @Override public List<Agent> agents() { return List.of(new Agent("configured", "Configured agent", true, "")); }

        @Override
        public String openSession(Consumer<Update> updates, Function<PermissionRequest, PermissionChoice> permissionHandler) {
            return "session-1";
        }

        @Override
        public String openSession(String agentId, Consumer<Update> updates,
                Function<PermissionRequest, PermissionChoice> permissionHandler) {
            opened.countDown();
            return "session-1";
        }

        @Override
        public String prompt(String sessionId, String text) {
            sent.add(new Sent(text, List.of()));
            return "end_turn";
        }

        @Override
        public String prompt(String sessionId, String text, List<ContextAttachment> attachments) {
            sent.add(new Sent(text, attachments));
            return "end_turn";
        }

        @Override public void cancel(String sessionId) { }
        @Override public void close(String sessionId) { }
    }
}
